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
import java.util.List;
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

    /** Copies of a title that nobody has: lendable, not out, not held. Locked, so two runs cannot hold the same copy twice. */
    private static final String FREE_COPIES = """
            select c.id from copy c where c.title_id = :title and c.status = 'LENDABLE'
               and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
               and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY')
            order by c.barcode, c.id for update of c""";

    ReservationService(ReservationRepository reservations, MemberRepository members, LoanRepository loans, CopyRepository copies,
                       Catalog catalog, AuditService audit, Clock clock, ShelfTapProperties props, JdbcClient jdbc) {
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

    /** The member row lock serialises one member's concurrent requests, so the open-reservation check cannot race itself. */
    @Transactional(noRollbackFor = ApiException.class)
    public UUID reserve(UUID memberId, UUID titleId) {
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
        // A reservation queues for a copy that is out. With one free on the shelf it would only wait for the next return, while the
        // member could take that copy today (and a free copy is never left beside a waiting reservation: see holdFreeCopies).
        if (title.copiesAvailable() > 0) {
            throw deny("RESERVE", titleId.toString(), ErrorCode.COPY_AVAILABLE, "a copy is free on the shelf: borrow it");
        }
        Reservation reservation = new Reservation();
        reservation.titleId = titleId;
        reservation.memberId = memberId;
        reservation.placedAt = clock.instant();
        reservation.status = WAITING;
        reservations.save(reservation);
        audit.log("RESERVE", titleId.toString(), "OK");
        return reservation.id;
    }

    /** Someone else's reservation answers NOT_FOUND, exactly like an unknown id. */
    @Transactional(noRollbackFor = ApiException.class)
    public void cancel(UUID memberId, UUID reservationId) {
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
        reservations.save(reservation);
        audit.log("RESERVE_CANCEL", reservationId.toString(), "OK");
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
                held.status = WAITING;
                held.readyAt = null;
                held.heldCopyId = null;
                reservations.save(held);
                audit.log("RESERVE_RELEASE", held.id.toString(), "COPY_" + copy.status.name());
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

    /** Holds that sat unclaimed past the pickup window expire and pass the copy on. */
    @Transactional
    public int expireHolds() {
        Instant cutoff = clock.instant().minus(props.loan().reservationHold());
        int expired = 0;
        for (Reservation reservation : reservations.findByStatusAndReadyAtBefore(READY, cutoff)) {
            UUID held = reservation.heldCopyId;
            reservation.status = EXPIRED;
            reservation.heldCopyId = null;
            reservations.save(reservation);
            audit.log(Actor.SYSTEM, null, "RESERVE_EXPIRE", reservation.id.toString(), "OK");
            copies.findById(held).ifPresent(this::promoteNext);
            expired++;
        }
        return expired;
    }

    private ApiException deny(String action, String target, ErrorCode code, String detail) {
        audit.log(action, target, "DENIED_" + code);
        return new ApiException(code, detail);
    }
}
