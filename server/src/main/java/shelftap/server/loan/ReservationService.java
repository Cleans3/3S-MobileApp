package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.audit.AuditService.Actor;
import shelftap.server.catalog.Catalog;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static shelftap.server.loan.Reservation.Status.CANCELLED;
import static shelftap.server.loan.Reservation.Status.EXPIRED;
import static shelftap.server.loan.Reservation.Status.READY;
import static shelftap.server.loan.Reservation.Status.WAITING;

/** Reservation lifecycle: WAITING, READY (a returned copy is held for the member), then FULFILLED / CANCELLED / EXPIRED. */
@Service
public class ReservationService {
    private final ReservationRepository reservations;
    private final MemberRepository members;
    private final LoanRepository loans;
    private final CopyRepository copies;
    private final Catalog catalog;
    private final AuditService audit;
    private final Clock clock;
    private final ShelfTapProperties props;
    private final JdbcClient jdbc;
    private final TicketStore tickets;

    /** Copies of a title that nobody has: lendable, not out, not held. Locked, so two runs cannot hold the same copy twice. */
    private static final String FREE_COPIES = """
            select c.id from copy c where c.title_id = :title and c.status = 'LENDABLE'
               and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
               and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY')
            order by c.barcode, c.id for update of c""";

    /** The same copies, read again after the lock: a fresh statement sees a hold that another request committed while we waited. */
    private static final String FREE_COPIES_NOW = """
            select c.id from copy c where c.title_id = :title and c.status = 'LENDABLE'
               and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
               and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY')
            order by c.barcode, c.id""";

    ReservationService(ReservationRepository reservations, MemberRepository members, LoanRepository loans, CopyRepository copies,
                       Catalog catalog, AuditService audit, Clock clock, ShelfTapProperties props, JdbcClient jdbc, TicketStore tickets) {
        this.tickets = tickets;
        this.reservations = reservations;
        this.members = members;
        this.loans = loans;
        this.copies = copies;
        this.catalog = catalog;
        this.audit = audit;
        this.clock = clock;
        this.props = props;
        this.jdbc = jdbc;
    }

    /**
     * Reserve a title (SPEC.md §6.3), by the copies free on the shelf: none queues (WAITING), one or more make a shelf hold, READY
     * at once with one copy held. `expectShelf` (the member confirmed a copy from the shelf) refuses with COPY_TAKEN instead of
     * queuing when the last one went meanwhile. The member row lock serialises one member's requests (one open reservation per
     * title and the hold limit cannot race themselves); the copy locks stop two members taking the same copy.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID reserve(UUID memberId, UUID titleId, boolean expectShelf) {
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        Catalog.TitleDetail title = catalog.find(titleId).orElse(null);
        if (title == null) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.NOT_FOUND, "title not found");
        }
        if (member.status != Member.Status.ACTIVE) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.FORBIDDEN, "membership suspended");
        }
        if (reservations.hasOpen(titleId, memberId) || loans.hasOpenLoanOnTitle(memberId, titleId)) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.ALREADY_RESERVED, "you already have this title reserved or on loan");
        }
        jdbc.sql(FREE_COPIES).param("title", titleId).query(UUID.class).list(); // lock them; read again below
        List<UUID> free = jdbc.sql(FREE_COPIES_NOW).param("title", titleId).query(UUID.class).list();
        Reservation reservation = new Reservation();
        reservation.titleId = titleId;
        reservation.memberId = memberId;
        reservation.placedAt = clock.instant();
        if (free.isEmpty()) {
            if (expectShelf) {
                throw deny("RESERVE", titleId.toString(), ErrorCode.COPY_TAKEN, "someone has just reserved the last free copy");
            }
            reservation.status = WAITING;
            saveWithTicket(reservation);
            audit.log("RESERVE", titleId.toString(), "OK");
            return reservation.id;
        }
        if (!member.identityVerified) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.IDENTITY_NOT_VERIFIED, "the library desk must verify your identity first");
        }
        if (reservations.countOpenShelfHolds(memberId) >= props.loan().maxShelfHolds()) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.HOLD_LIMIT_REACHED, "shelf hold limit reached");
        }
        reservation.status = READY;
        reservation.fromShelf = true;
        reservation.readyAt = reservation.placedAt;
        reservation.heldCopyId = free.get(0);
        saveWithTicket(reservation);
        audit.log("RESERVE", titleId.toString(), "OK_SHELF");
        return reservation.id;
    }

    private void saveWithTicket(Reservation reservation) {
        reservations.saveAndFlush(reservation); // the ticket row is SQL and points at it
        tickets.open("RESERVATION", reservation.titleId, reservation.id, null, reservation.placedAt);
    }

    /**
     * Read only: until when this copy is held for someone other than {@code takerId} ({@code null}: for anybody) with no way round.
     * A copy held from the shelf is no obstacle while the title has a free copy the hold can move to ({@link #swapShelfHold}).
     */
    public Optional<Instant> blockingHold(Copy copy, UUID takerId) {
        return jdbc.sql("""
                        select r.member_id, r.from_shelf, r.ready_at, c.holds_shelf_at
                        from reservation r join copy c on c.id = r.held_copy_id
                        where r.held_copy_id = :copy and r.status = 'READY'""")
                .param("copy", copy.id)
                .query((rs, n) -> {
                    boolean shelf = rs.getBoolean("from_shelf");
                    boolean staged = rs.getTimestamp("holds_shelf_at") != null;
                    if (rs.getObject("member_id", UUID.class).equals(takerId)
                            || (shelf && !staged && !jdbc.sql(FREE_COPIES_NOW).param("title", copy.titleId).query(UUID.class).list().isEmpty())) {
                        return Optional.<Instant>empty();
                    }
                    Instant ready = rs.getTimestamp("ready_at").toInstant();
                    return Optional.of(ready.plus(shelf ? props.loan().shelfHold() : props.loan().reservationHold()));
                })
                .optional().flatMap(held -> held);
    }

    /**
     * Hold swap (SPEC.md §6.3): a member at the shelf borrows a copy that is held from the shelf for someone else. If the title has
     * another free copy, the hold moves to it, keeping its readyAt and so its deadline, and the caller lends the copy in hand. True if
     * the hold moved. A queued reservation's copy (already on the holds shelf) never moves. Runs inside the checkout's transaction,
     * after it locked the member and this copy: it locks the free copies, then the reservation (lock order member, copy, reservation).
     */
    @Transactional
    public boolean swapShelfHold(Copy copy, UUID takerId) {
        // A plain read first: locking the reservation before the free copies would break the lock order.
        var peek = jdbc.sql("""
                        select r.member_id, r.from_shelf, c.holds_shelf_at
                        from reservation r join copy c on c.id = r.held_copy_id
                        where r.held_copy_id = :copy and r.status = 'READY'""")
                .param("copy", copy.id)
                .query((rs, n) -> new Object[]{rs.getObject("member_id", UUID.class), rs.getBoolean("from_shelf"), rs.getTimestamp("holds_shelf_at") != null})
                .optional().orElse(null);
        if (peek == null || !(Boolean) peek[1] || (Boolean) peek[2] || takerId.equals(peek[0])) {
            return false;
        }
        jdbc.sql(FREE_COPIES).param("title", copy.titleId).query(UUID.class).list(); // lock them; read again below
        List<UUID> free = jdbc.sql(FREE_COPIES_NOW).param("title", copy.titleId).query(UUID.class).list();
        if (free.isEmpty()) {
            return false;
        }
        Reservation held = reservations.findByHeldCopyIdAndStatus(copy.id, READY).orElse(null);
        boolean stagedNow = jdbc.sql("select holds_shelf_at is not null from copy where id = :id").param("id", copy.id).query(Boolean.class).single();
        if (held == null || !held.fromShelf || stagedNow || held.memberId.equals(takerId)) {
            return false; // it changed while we waited for the locks
        }
        held.heldCopyId = free.get(0);
        reservations.saveAndFlush(held);
        audit.log("RESERVE_SWAP", held.id.toString(), "OK");
        return true;
    }

    /** Someone else's reservation answers NOT_FOUND, exactly like an unknown id. */
    @Transactional(noRollbackFor = ApiException.class)
    public void cancel(UUID memberId, UUID reservationId) {
        members.lockById(memberId); // first, so a cancel and a checkout or hand-over of this reservation run one after the other
        Reservation reservation = reservations.lockById(reservationId).filter(r -> r.memberId.equals(memberId)).orElse(null);
        if (reservation == null || (reservation.status != CANCELLED && !reservation.isOpen())) {
            throw deny("RESERVE_CANCEL", reservationId.toString(), ErrorCode.NOT_FOUND, "reservation not found");
        }
        if (reservation.status == CANCELLED) {
            return;
        }
        UUID held = reservation.status == READY ? reservation.heldCopyId : null;
        reservation.status = CANCELLED;
        reservation.heldCopyId = null;
        // Flush release before promoteNext so the partial unique index never sees two READY rows for the same copy.
        reservations.saveAndFlush(reservation);
        audit.log("RESERVE_CANCEL", reservationId.toString(), "OK");
        forgetIfHistoryOff(reservation);
        if (held != null) {
            copies.findById(held).ifPresent(this::promoteNext);
        }
    }

    /** A copy just became free (returned, or its hold ended): the oldest waiting reservation for the title gets it. True if one did. */
    @Transactional
    public boolean promoteNext(Copy copy) {
        if (copy.status != Copy.Status.LENDABLE) {
            return false;
        }
        Reservation next = reservations.findFirstByTitleIdAndStatusOrderBySeqAsc(copy.titleId, WAITING).orElse(null);
        if (next == null) {
            return false;
        }
        next.status = READY;
        next.readyAt = clock.instant();
        next.heldCopyId = copy.id;
        reservations.save(next);
        audit.log(Actor.SYSTEM, null, "RESERVE_READY", next.id.toString(), copy.id.toString());
        return true;
    }

    /**
     * Every free copy of the title goes to a waiting reservation, oldest first, until the copies or the queue run out. Called when
     * staff add a copy or change one, and by the hourly maintenance run, so a copy is never left on the shelf while someone waits.
     */
    @Transactional
    public int holdFreeCopies(UUID titleId) {
        reservations.flush(); // the query below is SQL: a release still in the persistence context must be in the database first
        int held = 0;
        for (UUID copyId : jdbc.sql(FREE_COPIES).param("title", titleId).query(UUID.class).list()) {
            if (!promoteNext(copies.findById(copyId).orElseThrow())) {
                break; // nobody left waiting
            }
            held++;
        }
        return held;
    }

    /**
     * Staff changed a copy. A held copy that is no longer lendable (withdrawn, lost) gives its reservation back to the queue, at its
     * old place ({@code seq} does not change), and the title's free copies, this one included if it became lendable, are handed out.
     */
    @Transactional
    public void copyChanged(UUID copyId) {
        Copy copy = copies.findById(copyId).orElseThrow();
        if (copy.status != Copy.Status.LENDABLE) {
            reservations.findByHeldCopyIdAndStatus(copyId, READY).ifPresent(held -> {
                held.readyAt = null;
                held.heldCopyId = null;
                if (held.fromShelf && reservations.hasOpenQueued(held.titleId, held.memberId)) {
                    held.status = CANCELLED; // the member already queues for the title (their other shelf hold of it went first)
                } else {
                    held.status = WAITING; // a shelf hold becomes an ordinary queued reservation
                    held.fromShelf = false;
                }
                reservations.saveAndFlush(held);
                audit.log("RESERVE_RELEASE", held.id.toString(), "COPY_" + copy.status.name());
                forgetIfHistoryOff(held);
            });
        }
        holdFreeCopies(copy.titleId);
    }

    /** The maintenance run's sweep: every title someone waits for gets its free copies (a copy freed by a path that missed it). */
    @Transactional
    public int holdFreeCopiesEverywhere() {
        List<UUID> titles = jdbc.sql("select distinct title_id from reservation where status = 'WAITING'").query(UUID.class).list();
        int held = 0;
        for (UUID titleId : titles) {
            held += holdFreeCopies(titleId);
        }
        return held;
    }

    /** Holds that sat unclaimed past the pickup window (shorter for a shelf hold) expire and pass the copy on. */
    @Transactional
    public int expireHolds() {
        Instant now = clock.instant();
        Instant queuedCutoff = now.minus(props.loan().reservationHold());
        Instant shelfCutoff = now.minus(props.loan().shelfHold());
        List<UUID> dueIds = new ArrayList<>(jdbc.sql("""
                        select id from reservation
                        where status = 'READY'
                          and ((from_shelf = false and ready_at < :queuedCutoff)
                            or (from_shelf = true and ready_at < :shelfCutoff))
                        order by seq asc""")
                .param("queuedCutoff", LoanViews.odt(queuedCutoff))
                .param("shelfCutoff", LoanViews.odt(shelfCutoff))
                .query(UUID.class).list());
        int expired = 0;
        for (UUID id : dueIds) {
            Reservation reservation = reservations.lockById(id).orElse(null);
            if (reservation == null || reservation.status != READY || reservation.readyAt == null) {
                continue;
            }
            Instant cutoff = reservation.fromShelf ? shelfCutoff : queuedCutoff;
            if (!reservation.readyAt.isBefore(cutoff)) {
                continue; // changed while waiting for lock
            }
            UUID held = reservation.heldCopyId;
            reservation.status = EXPIRED;
            reservation.heldCopyId = null;
            // Flush release before promoteNext so the partial unique index never sees two READY rows for the same copy.
            reservations.saveAndFlush(reservation);
            audit.log(Actor.SYSTEM, null, "RESERVE_EXPIRE", reservation.id.toString(), "OK");
            forgetIfHistoryOff(reservation);
            if (held != null) {
                copies.findById(held).ifPresent(this::promoteNext);
            }
            expired++;
        }
        return expired;
    }

    /**
     * A closed reservation is reading data: with history off it goes as it closes, and the ticket of a cancelled or expired one with
     * it (database cascade). A fulfilled one must have handed its ticket to the loan first.
     */
    void forgetIfHistoryOff(Reservation reservation) {
        if (!reservation.isOpen() && !members.findById(reservation.memberId).map(m -> m.historyEnabled).orElse(true)) {
            reservations.delete(reservation);
        }
    }

    private ApiException deny(String action, String target, ErrorCode code, String detail) {
        audit.log(action, target, "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
