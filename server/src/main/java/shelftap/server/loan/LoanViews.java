package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

/** Read side of loans, history and reservations: the joined shapes of API.md. Callers always pass the member from the token. */
@Component
public class LoanViews {
    public record LoanDto(UUID loanId, UUID copyId, UUID titleId, String title, String barcode, Instant outAt,
                          Instant dueAt, Instant returnedAt, int renewals, boolean renewable, String status,
                          long depositVnd, Instant expiresAt) {
    }

    public record TicketDto(UUID loanId, UUID memberId, String memberName, String title, String barcode, String tagId,
                            String status, long depositVnd, Instant requestedAt, Instant outAt, Instant dueAt,
                            Instant returnedAt, Instant expiresAt, int overdueDays) {
    }

    public record ReturnPreviewDto(TicketDto ticket, long fineVnd) {
    }

    public record HistoryItem(UUID titleId, String title, Instant outAt, Instant returnedAt) {
    }

    public record ReservationDto(UUID reservationId, UUID titleId, String title, Instant placedAt, Instant readyAt, String status) {
    }

    public record FineDto(UUID fineId, UUID loanId, int amountVnd, Instant paidAt) {
        public static FineDto of(Fine f) {
            return new FineDto(f.id, f.loanId, f.amountVnd, f.paidAt);
        }
    }

    public record ReturnResultDto(LoanDto loan, FineDto fine) {
    }

    /** `renewable` mirrors LoanService.renew: still out, renewal left, not overdue, nobody else waiting for the title. */
    private static final String LOAN_SELECT = """
            select l.id, l.copy_id, t.id as title_id, t.title, c.barcode, l.out_at, l.due_at, l.returned_at, l.renewals,
                   (l.returned_at is null and l.status = 'BORROWED' and l.renewals < :maxRenewals and l.due_at >= :now and not exists (
                       select 1 from reservation r where r.title_id = t.id and r.member_id is distinct from l.member_id
                          and r.status in ('WAITING', 'READY'))) as renewable, l.status, l.deposit_vnd, l.expires_at
            from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id\s""";

    private static final String RESERVATION_SELECT = """
            select r.id, r.title_id, t.title, r.placed_at, r.ready_at, r.status
            from reservation r join title t on t.id = r.title_id\s""";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final PolicyService policy;

    LoanViews(JdbcClient jdbc, Clock clock, PolicyService policy) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = policy;
    }

    public List<LoanDto> current(UUID memberId) {
        return jdbc.sql(LOAN_SELECT + "where l.member_id = :member and l.returned_at is null order by l.due_at, l.id")
                .param("maxRenewals", policy.current().maxRenewals()).param("now", odt(clock.instant())).param("member", memberId)
                .query(LoanViews::loan).list();
    }

    public Optional<LoanDto> loan(UUID loanId) {
        return jdbc.sql(LOAN_SELECT + "where l.id = :id")
                .param("maxRenewals", policy.current().maxRenewals()).param("now", odt(clock.instant())).param("id", loanId)
                .query(LoanViews::loan).optional();
    }

    public List<HistoryItem> history(UUID memberId) {
        return jdbc.sql("""
                        select t.id as title_id, t.title, l.out_at, l.returned_at
                        from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                        where l.member_id = :member and l.status in ('RETURNED', 'LOST')
                        order by l.returned_at desc, l.id limit 500""")
                .param("member", memberId)
                .query((rs, n) -> new HistoryItem(rs.getObject("title_id", UUID.class), rs.getString("title"),
                        instant(rs, "out_at"), instant(rs, "returned_at")))
                .list();
    }

    /**
     * The librarian's ticket list: {@code state} is PENDING, BORROWED, OVERDUE or CLOSED. Closed tickets carry no member:
     * who read what is history, which staff never see (Decree 13/2023).
     */
    public List<TicketDto> tickets(String state) {
        String where = switch (state) {
            case "PENDING" -> "l.status = 'PENDING' order by l.out_at desc";
            case "BORROWED" -> "l.status = 'BORROWED' order by l.out_at desc";
            case "OVERDUE" -> "l.status = 'BORROWED' and l.due_at < :now order by l.due_at";
            case "CLOSED" -> "l.status in ('RETURNED', 'CANCELLED', 'LOST') order by l.returned_at desc";
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "unknown state");
        };
        return ticketQuery(where + ", l.id limit 200", null);
    }

    public Optional<TicketDto> ticket(UUID loanId) {
        return ticketQuery("l.id = :id", loanId).stream().findFirst();
    }

    private List<TicketDto> ticketQuery(String where, UUID loanId) {
        Instant now = clock.instant();
        var query = jdbc.sql("""
                select l.id, l.member_id, m.full_name, t.title, c.barcode, c.tag_id, l.status, l.deposit_vnd, l.out_at,
                       l.due_at, l.returned_at, l.expires_at
                from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                     left join member m on m.id = l.member_id
                where\s""" + where);
        if (where.contains(":now")) {
            query = query.param("now", odt(now));
        }
        if (loanId != null) {
            query = query.param("id", loanId);
        }
        return query.query((rs, n) -> {
            String status = rs.getString("status");
            boolean open = status.equals("PENDING") || status.equals("BORROWED");
            Instant due = instant(rs, "due_at");
            int overdue = status.equals("BORROWED") && now.isAfter(due)
                    ? (int) ((java.time.Duration.between(due, now).toSeconds() + 86_399) / 86_400) : 0;
            return new TicketDto(rs.getObject("id", UUID.class), open ? rs.getObject("member_id", UUID.class) : null,
                    open ? rs.getString("full_name") : null, rs.getString("title"), rs.getString("barcode"),
                    rs.getString("tag_id"), status, rs.getLong("deposit_vnd"), instant(rs, "out_at"),
                    status.equals("PENDING") ? null : instant(rs, "out_at"), status.equals("PENDING") ? null : due,
                    instant(rs, "returned_at"), instant(rs, "expires_at"), overdue);
        }).list();
    }

    public List<ReservationDto> reservations(UUID memberId) {
        return jdbc.sql(RESERVATION_SELECT + "where r.member_id = :member order by r.seq desc limit 200")
                .param("member", memberId).query(LoanViews::reservation).list();
    }

    public Optional<ReservationDto> reservation(UUID reservationId) {
        return jdbc.sql(RESERVATION_SELECT + "where r.id = :id").param("id", reservationId)
                .query(LoanViews::reservation).optional();
    }

    public static OffsetDateTime odt(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static LoanDto loan(ResultSet rs, int n) throws SQLException {
        return new LoanDto(rs.getObject("id", UUID.class), rs.getObject("copy_id", UUID.class),
                rs.getObject("title_id", UUID.class), rs.getString("title"), rs.getString("barcode"),
                instant(rs, "out_at"), instant(rs, "due_at"), instant(rs, "returned_at"),
                rs.getInt("renewals"), rs.getBoolean("renewable"), rs.getString("status"), rs.getLong("deposit_vnd"),
                instant(rs, "expires_at"));
    }

    private static ReservationDto reservation(ResultSet rs, int n) throws SQLException {
        return new ReservationDto(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class),
                rs.getString("title"), instant(rs, "placed_at"), instant(rs, "ready_at"), rs.getString("status"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
