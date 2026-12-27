package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import shelftap.server.config.ShelfTapProperties;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read side of loans, history and reservations: the joined shapes of API.md. Callers always pass the member from the token. */
@Component
public class LoanViews {
    public record LoanDto(UUID loanId, UUID copyId, UUID titleId, String title, String barcode, Instant outAt,
                          Instant dueAt, Instant returnedAt, int renewals, boolean renewable, String ticketCode, int overdueDays, int fineDueVnd,
                          LossStore.Report report, long replacementVnd) {
    }

    public record HistoryItem(UUID titleId, String title, Instant outAt, Instant returnedAt) {
    }

    /** `holdUntil` is set only while READY: pick the copy up before it (a shelf hold has the shorter window). */
    public record ReservationDto(UUID reservationId, UUID titleId, String title, Instant placedAt, Instant readyAt, String status,
                                 boolean fromShelf, Instant holdUntil, String ticketCode, boolean onHoldsShelf, String barcode, String shelf) {
    }

    public record FineDto(UUID fineId, UUID loanId, int amountVnd, Instant paidAt, Fine.Kind kind) {
        public static FineDto of(Fine f) {
            return new FineDto(f.id, f.loanId, f.amountVnd, f.paidAt, f.kind);
        }
    }

    /** `heldFor` is the desk's only: a member returning a book learns that it is held ({@code held}), not for whom. */
    public record ReturnResultDto(LoanDto loan, FineDto fine, boolean held, HeldFor heldFor) {
    }

    public record HeldFor(UUID reservationId, UUID memberId, String fullName, Instant holdUntil) {
    }

    /** `fromShelf`: a shelf hold, the copy is still on the open shelf at `shelf` until staff move it to the holds shelf. */
    public record HoldRow(UUID reservationId, UUID titleId, String title, UUID copyId, String barcode, String tagId, String coverUrl,
                          String shelf, UUID memberId, String fullName, Instant readyAt, Instant holdUntil, boolean fromShelf,
                          String ticketCode, boolean onHoldsShelf) {
    }

    /** `ToClearRow` of API.md: a LENDABLE copy still marked on the holds shelf with no READY hold and not on loan. No member data. */
    public record ToClearRow(UUID copyId, UUID titleId, String title, String coverUrl, String barcode, String tagId, String shelf) {
    }

    /** `renewable` mirrors LoanService.renew: still out, renewal left, not overdue, no open report, nobody else waiting for the title (a shelf hold is not waiting). */
    private static final String LOAN_SELECT = """
            select l.id, l.copy_id, t.id as title_id, t.title, c.barcode, l.out_at, l.due_at, l.returned_at, l.renewals,
                   (select k.number from ticket k where k.loan_id = l.id) as ticket_number,
                   t.replacement_price_vnd, p.kind as report_kind, p.source as report_source, p.reported_at,
                   (l.returned_at is null and l.renewals < :maxRenewals and l.due_at >= :now and p.id is null and not exists (
                       select 1 from reservation r where r.title_id = t.id and r.member_id is distinct from l.member_id
                          and not r.from_shelf and r.status in ('WAITING', 'READY'))) as renewable
            from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                 left join loan_report p on p.loan_id = l.id and p.status = 'OPEN'\s""";

    private static final String RESERVATION_SELECT = """
            select r.id, r.title_id, t.title, r.placed_at, r.ready_at, r.status, r.from_shelf,
                   c.barcode, c.shelf, c.holds_shelf_at,
                   (select k.number from ticket k where k.reservation_id = r.id) as ticket_number
            from reservation r join title t on t.id = r.title_id left join copy c on c.id = r.held_copy_id\s""";

    private static final String HOLD_SELECT = """
            select r.id, r.title_id, t.title, c.id as copy_id, c.barcode, c.tag_id, t.cover_url, c.shelf,
                   r.member_id, m.full_name, r.ready_at, r.from_shelf,
                   (c.holds_shelf_at is not null) as on_holds_shelf,
                   k.number as ticket_number
            from reservation r
                 join title t on t.id = r.title_id
                 join copy c on c.id = r.held_copy_id
                 join member m on m.id = r.member_id
                 left join ticket k on k.reservation_id = r.id\s""";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final int maxRenewals;
    private final int finePerDayVnd;
    private final ShelfTapProperties.Loan policy;
    private final Duration hold;
    private final Duration shelfHold;

    LoanViews(JdbcClient jdbc, Clock clock, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.maxRenewals = props.loan().maxRenewals();
        this.finePerDayVnd = props.loan().finePerDayVnd();
        this.policy = props.loan();
        this.hold = props.loan().reservationHold();
        this.shelfHold = props.loan().shelfHold();
    }

    /** The reservation a copy is held for now, if any. */
    public Optional<HeldFor> heldFor(UUID copyId) {
        return jdbc.sql("""
                        select r.id, r.member_id, m.full_name, r.ready_at, r.from_shelf
                        from reservation r join member m on m.id = r.member_id
                        where r.held_copy_id = :copy and r.status = 'READY'""")
                .param("copy", copyId)
                .query((rs, n) -> new HeldFor(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class),
                        rs.getString("full_name"), holdUntil(rs)))
                .optional();
    }

    /** The desk's holds shelf: copies held for a READY reservation, the hold ending first at the top. */
    public List<HoldRow> holds() {
        return jdbc.sql(HOLD_SELECT + "where r.status = 'READY' order by r.ready_at, r.id limit 500")
                .query(this::holdRow)
                .list().stream()
                .sorted(java.util.Comparator.comparing(HoldRow::holdUntil).thenComparing(HoldRow::readyAt)) // the hold ending first on top
                .toList();
    }

    public Optional<HoldRow> hold(UUID reservationId) {
        return jdbc.sql(HOLD_SELECT + "where r.id = :id and r.status = 'READY'")
                .param("id", reservationId)
                .query(this::holdRow)
                .optional();
    }

    /** LENDABLE copies still marked on the holds shelf with no READY hold and not on loan. */
    public List<ToClearRow> toClear() {
        return jdbc.sql("""
                        select c.id, c.title_id, t.title, t.cover_url, c.barcode, c.tag_id, c.shelf
                        from copy c join title t on t.id = c.title_id
                        where c.holds_shelf_at is not null
                          and c.status = 'LENDABLE'
                          and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY')
                          and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
                        order by c.holds_shelf_at asc, c.barcode asc, c.id asc
                        limit 500""")
                .query((rs, n) -> new ToClearRow(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class),
                        rs.getString("title"), rs.getString("cover_url"), rs.getString("barcode"),
                        rs.getString("tag_id"), rs.getString("shelf")))
                .list();
    }

    private HoldRow holdRow(ResultSet rs, int n) throws SQLException {
        return new HoldRow(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class), rs.getString("title"),
                rs.getObject("copy_id", UUID.class), rs.getString("barcode"), rs.getString("tag_id"),
                rs.getString("cover_url"), rs.getString("shelf"),
                rs.getObject("member_id", UUID.class), rs.getString("full_name"),
                instant(rs, "ready_at"), holdUntil(rs), rs.getBoolean("from_shelf"),
                ticketCode(rs), rs.getBoolean("on_holds_shelf"));
    }

    public List<LoanDto> current(UUID memberId) {
        return jdbc.sql(LOAN_SELECT + "where l.member_id = :member and l.returned_at is null order by l.due_at, l.id")
                .param("maxRenewals", maxRenewals).param("now", odt(clock.instant())).param("member", memberId)
                .query(this::loanRow).list();
    }

    public Optional<LoanDto> loan(UUID loanId) {
        return jdbc.sql(LOAN_SELECT + "where l.id = :id")
                .param("maxRenewals", maxRenewals).param("now", odt(clock.instant())).param("id", loanId)
                .query(this::loanRow).optional();
    }

    public List<HistoryItem> history(UUID memberId) {
        return jdbc.sql("""
                        select t.id as title_id, t.title, l.out_at, l.returned_at
                        from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                        where l.member_id = :member and l.returned_at is not null
                        order by l.returned_at desc, l.id limit 500""")
                .param("member", memberId)
                .query((rs, n) -> new HistoryItem(rs.getObject("title_id", UUID.class), rs.getString("title"),
                        instant(rs, "out_at"), instant(rs, "returned_at")))
                .list();
    }

    /** `openOnly`: WAITING and READY, what a session that may not read the history gets. */
    public List<ReservationDto> reservations(UUID memberId, boolean openOnly) {
        return jdbc.sql(RESERVATION_SELECT + "where r.member_id = :member "
                        + (openOnly ? "and r.status in ('WAITING', 'READY') " : "") + "order by r.seq desc limit 200")
                .param("member", memberId).query(this::reservationRow).list();
    }

    public Optional<ReservationDto> reservation(UUID reservationId) {
        return jdbc.sql(RESERVATION_SELECT + "where r.id = :id").param("id", reservationId)
                .query(this::reservationRow).optional();
    }

    public static OffsetDateTime odt(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** An open overdue loan carries the fine a return now would charge (an estimate: the fine is recorded at the return). */
    private LoanDto loanRow(ResultSet rs, int n) throws SQLException {
        Instant dueAt = instant(rs, "due_at");
        Instant returnedAt = instant(rs, "returned_at");
        int late = returnedAt == null ? Math.toIntExact(LoanService.overdueDays(dueAt, clock.instant())) : 0;
        return new LoanDto(rs.getObject("id", UUID.class), rs.getObject("copy_id", UUID.class),
                rs.getObject("title_id", UUID.class), rs.getString("title"), rs.getString("barcode"),
                instant(rs, "out_at"), dueAt, returnedAt,
                rs.getInt("renewals"), rs.getBoolean("renewable"), ticketCode(rs), late, late * finePerDayVnd,
                report(rs), policy.replacementVnd(rs.getObject("replacement_price_vnd", Integer.class)));
    }

    /** The open report joined as `report_kind`, `report_source`, `reported_at`, or null. */
    static LossStore.Report report(ResultSet rs) throws SQLException {
        String kind = rs.getString("report_kind");
        return kind == null ? null : new LossStore.Report(kind, rs.getString("report_source"), instant(rs, "reported_at"));
    }

    private ReservationDto reservationRow(ResultSet rs, int n) throws SQLException {
        String status = rs.getString("status");
        boolean ready = "READY".equals(status);
        boolean onHoldsShelf = ready && rs.getTimestamp("holds_shelf_at") != null;
        return new ReservationDto(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class),
                rs.getString("title"), instant(rs, "placed_at"), instant(rs, "ready_at"), status,
                rs.getBoolean("from_shelf"), ready ? holdUntil(rs) : null, ticketCode(rs),
                onHoldsShelf, ready ? rs.getString("barcode") : null,
                ready && !onHoldsShelf ? rs.getString("shelf") : null);
    }

    private static String ticketCode(ResultSet rs) throws SQLException {
        long number = rs.getLong("ticket_number");
        return rs.wasNull() ? null : TicketStore.code(number);
    }

    /** The desk's answer to a return: who the copy is now held for, so it goes on the holds shelf and not back among the open ones. */
    public ReturnResultDto deskReturn(LoanService.ReturnedLoan returned) {
        LoanDto loan = loan(returned.loanId()).orElseThrow();
        HeldFor heldFor = heldFor(loan.copyId()).orElse(null);
        return new ReturnResultDto(loan, returned.fine() == null ? null : FineDto.of(returned.fine()), heldFor != null, heldFor);
    }

    /** When a READY hold ends: `ready_at` plus the window of its kind. Needs the columns `ready_at` and `from_shelf`. */
    private Instant holdUntil(ResultSet rs) throws SQLException {
        Instant readyAt = instant(rs, "ready_at");
        return readyAt == null ? null : readyAt.plus(rs.getBoolean("from_shelf") ? shelfHold : hold);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
