package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Staff phone lookups, exit checks and holds-shelf staging/clearing.
 * Lookup and exit-check never return member data, and tag/barcode values never enter audit targets.
 */
@Service
public class DeskLookupService {
    private static final Pattern TAG_ID = Pattern.compile("[0-9A-F]{14}|[0-9A-F]{16}");
    private static final Pattern ISBN = Pattern.compile("\\d{9}[0-9X]|\\d{13}");

    public record DeskHold(UUID reservationId, String ticketCode, Instant holdUntil, boolean fromShelf) {
    }

    public record DeskCopy(UUID copyId, String barcode, String tagId, String shelf, String status,
                           boolean onLoan, Instant dueAt, boolean onHoldsShelf, DeskHold hold, String belongs) {
    }

    public record DeskLookup(DeskCopy copy, UUID titleId, String title, List<String> authors, String isbn, String coverUrl) {
    }

    public record ExitCheck(UUID copyId, String title, String coverUrl, String barcode, boolean onLoan) {
    }

    private final JdbcClient jdbc;
    private final CopyRepository copies;
    private final ReservationRepository reservations;
    private final LoanRepository loans;
    private final LoanViews views;
    private final AuditService audit;
    private final Clock clock;
    private final Duration reservationHold;
    private final Duration shelfHold;

    DeskLookupService(JdbcClient jdbc, CopyRepository copies, ReservationRepository reservations, LoanRepository loans,
                      LoanViews views, AuditService audit, Clock clock, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.copies = copies;
        this.reservations = reservations;
        this.loans = loans;
        this.views = views;
        this.audit = audit;
        this.clock = clock;
        this.reservationHold = props.loan().reservationHold();
        this.shelfHold = props.loan().shelfHold();
    }

    /** Matches a tag id (upper-cased), else a copy barcode (trimmed), else an ISBN (hyphens stripped, copy null). */
    public DeskLookup lookup(String code) {
        String trimmed = cleanCode(code);
        Optional<UUID> copyId = resolveCopyId(trimmed);
        if (copyId.isPresent()) {
            DeskCopy copy = deskCopy(copyId.get());
            return jdbc.sql("select t.id, t.title, t.authors, t.isbn, t.cover_url "
                            + "from copy c join title t on t.id = c.title_id where c.id = :id")
                    .param("id", copyId.get())
                    .query((rs, n) -> new DeskLookup(copy, rs.getObject("id", UUID.class), rs.getString("title"),
                            strings(rs, "authors"), rs.getString("isbn"), rs.getString("cover_url")))
                    .single();
        }
        String isbn = trimmed.replace("-", "").toUpperCase(Locale.ROOT);
        if (ISBN.matcher(isbn).matches()) {
            return jdbc.sql("select id, title, authors, isbn, cover_url from title "
                            + "where replace(isbn, '-', '') = :isbn order by id limit 1")
                    .param("isbn", isbn)
                    .query((rs, n) -> new DeskLookup(null, rs.getObject("id", UUID.class), rs.getString("title"),
                            strings(rs, "authors"), rs.getString("isbn"), rs.getString("cover_url")))
                    .optional()
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book matches this code"));
        }
        throw new ApiException(ErrorCode.NOT_FOUND, "no book matches this code");
    }

    /** Staff exit check authorised by the staff token; gate key never enters the phone. Audits copyId only. */
    @Transactional
    public ExitCheck exitCheck(String code) {
        UUID copyId = resolveCopyId(cleanCode(code))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book matches this code"));
        ExitCheck result = jdbc.sql("""
                        select c.id, t.title, t.cover_url, c.barcode,
                               exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null) as on_loan
                        from copy c join title t on t.id = c.title_id where c.id = :id""")
                .param("id", copyId)
                .query((rs, n) -> new ExitCheck(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getString("cover_url"), rs.getString("barcode"), rs.getBoolean("on_loan")))
                .single();
        audit.log("EXIT_CHECK", copyId.toString(), result.onLoan() ? "ON_LOAN" : "NOT_ON_LOAN");
        return result;
    }

    /**
     * Marks a copy as physically on the holds shelf. Locks the copy before the reservation (lock order member, copy, reservation).
     * Does not touch readyAt: staging never extends the pickup window.
     */
    @Transactional
    public LoanViews.HoldRow stageOnHoldsShelf(String code) {
        UUID copyId = resolveCopyId(cleanCode(code))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book matches this code"));
        Copy copy = copies.lockById(copyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "copy not found"));
        if (copy.status != Copy.Status.LENDABLE) {
            throw new ApiException(ErrorCode.CONFLICT, "copy is not lendable");
        }
        if (loans.existsByCopyIdAndReturnedAtIsNull(copy.id)) {
            throw new ApiException(ErrorCode.CONFLICT, "copy is on loan");
        }
        Reservation direct = reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY).orElse(null);
        if (direct != null) {
            if (copy.holdsShelfAt == null) {
                copy.holdsShelfAt = clock.instant();
                copies.saveAndFlush(copy);
            }
            audit.log("HOLD_SHELVE", copy.id.toString(), "OK");
            return views.hold(direct.id).orElseThrow();
        }
        // Free copy: move the earliest-deadline unstaged fromShelf hold of this title to this copy.
        List<UUID> candidates = jdbc.sql("""
                        select r.id from reservation r
                        join copy old_c on old_c.id = r.held_copy_id
                        where r.title_id = :title
                          and r.status = 'READY'
                          and r.from_shelf = true
                          and old_c.holds_shelf_at is null
                        order by r.ready_at asc, r.seq asc
                        for update of r skip locked""")
                .param("title", copy.titleId)
                .query(UUID.class).list();
        for (UUID candidateId : candidates) {
            Reservation held = reservations.lockById(candidateId).orElse(null);
            if (held == null || held.status != Reservation.Status.READY || !held.fromShelf || held.heldCopyId == null) {
                continue;
            }
            boolean oldStaged = jdbc.sql("select holds_shelf_at is not null from copy where id = :id")
                    .param("id", held.heldCopyId).query(Boolean.class).single();
            if (oldStaged) {
                continue;
            }
            held.heldCopyId = copy.id;
            copy.holdsShelfAt = clock.instant();
            reservations.saveAndFlush(held);
            copies.saveAndFlush(copy);
            audit.log("HOLD_SHELVE", copy.id.toString(), "OK");
            return views.hold(held.id).orElseThrow();
        }
        throw new ApiException(ErrorCode.CONFLICT, "no ready hold for this copy");
    }

    /** Clears holds_shelf_at when staff return a book to the open shelf. Repeat is 200. */
    @Transactional
    public DeskCopy returnToOpenShelf(String code) {
        UUID copyId = resolveCopyId(cleanCode(code))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book matches this code"));
        Copy copy = copies.lockById(copyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "copy not found"));
        if (reservations.findByHeldCopyIdAndStatus(copy.id, Reservation.Status.READY).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "copy is still held for a reservation");
        }
        if (copy.holdsShelfAt != null) {
            copy.holdsShelfAt = null;
            copies.saveAndFlush(copy);
        }
        audit.log("HOLD_UNSHELVE", copy.id.toString(), "OK");
        return deskCopy(copy.id);
    }

    public DeskCopy deskCopy(UUID copyId) {
        return jdbc.sql("""
                        select c.id, c.barcode, c.tag_id, c.shelf, c.status, c.holds_shelf_at,
                               l.due_at as loan_due_at,
                               r.id as res_id, r.ready_at, r.from_shelf, k.number as ticket_number
                        from copy c
                             left join loan l on l.copy_id = c.id and l.returned_at is null
                             left join reservation r on r.held_copy_id = c.id and r.status = 'READY'
                             left join ticket k on k.reservation_id = r.id
                        where c.id = :id""")
                .param("id", copyId)
                .query((rs, n) -> {
                    String status = rs.getString("status");
                    Instant dueAt = instant(rs, "loan_due_at");
                    boolean onLoan = dueAt != null;
                    boolean onHoldsShelf = rs.getTimestamp("holds_shelf_at") != null;
                    UUID resId = rs.getObject("res_id", UUID.class);
                    DeskHold hold = null;
                    if (resId != null) {
                        boolean fromShelf = rs.getBoolean("from_shelf");
                        Instant readyAt = instant(rs, "ready_at");
                        Instant holdUntil = readyAt == null ? null : readyAt.plus(fromShelf ? shelfHold : reservationHold);
                        long num = rs.getLong("ticket_number");
                        String ticketCode = rs.wasNull() ? null : TicketStore.code(num);
                        hold = new DeskHold(resId, ticketCode, holdUntil, fromShelf);
                    }
                    String belongs;
                    if (onLoan) {
                        belongs = "READER";
                    } else if (!"LENDABLE".equals(status)) {
                        belongs = "OFF_SHELF";
                    } else if (hold != null) {
                        belongs = "HOLDS_SHELF";
                    } else {
                        belongs = "OPEN_SHELF";
                    }
                    return new DeskCopy(rs.getObject("id", UUID.class), rs.getString("barcode"), rs.getString("tag_id"),
                            rs.getString("shelf"), status, onLoan, dueAt, onHoldsShelf, hold, belongs);
                })
                .single();
    }

    private Optional<UUID> resolveCopyId(String trimmed) {
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (TAG_ID.matcher(upper).matches()) {
            Optional<UUID> byTag = jdbc.sql("select id from copy where tag_id = :tag").param("tag", upper).query(UUID.class).optional();
            if (byTag.isPresent()) {
                return byTag;
            }
        }
        return jdbc.sql("select id from copy where barcode = :barcode").param("barcode", trimmed).query(UUID.class).optional();
    }

    private static String cleanCode(String code) {
        String trimmed = code == null ? "" : code.strip();
        if (trimmed.isEmpty() || trimmed.length() > 40) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "code must be 1 to 40 characters");
        }
        return trimmed;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return List.of((String[]) array.getArray());
    }
}
