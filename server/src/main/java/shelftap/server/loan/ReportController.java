package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Staff reports (SecurityConfig). Decree 13/2023: only what is out or unpaid now names a member; popularity is counted
 * per title and activity per member, never "who read what" from the past.
 */
@RestController
@RequestMapping("/api/reports")
class ReportController {
    record OverdueRow(UUID loanId, UUID memberId, String fullName, String title, String barcode, Instant dueAt,
                      long daysLate, long fineVnd) {
    }

    record FineRow(UUID fineId, UUID memberId, String fullName, int amountVnd, Instant assessedAt, Instant paidAt) {
    }

    record TitleCount(UUID titleId, String title, long loans) {
    }

    record MemberCount(UUID memberId, String fullName, long loans) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    private final PolicyService policy;
    private final AuditService audit;

    ReportController(JdbcClient jdbc, Clock clock, PolicyService policy, AuditService audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = policy;
        this.audit = audit;
    }

    @GetMapping("/overdue")
    List<OverdueRow> overdue() {
        Instant now = clock.instant();
        long perDay = policy.current().finePerDayVnd();
        audit.log("REPORT_VIEW", "overdue", "OK");
        return jdbc.sql("""
                        select l.id, m.id as member_id, m.full_name, t.title, c.barcode, l.due_at
                        from loan l join member m on m.id = l.member_id join copy c on c.id = l.copy_id
                             join title t on t.id = c.title_id
                        where l.status = 'BORROWED' and l.returned_at is null and l.due_at < :now
                        order by l.due_at, l.id limit 500""")
                .param("now", odt(now))
                .query((rs, n) -> {
                    Instant due = instant(rs, "due_at");
                    long days = (Duration.between(due, now).toSeconds() + 86_399) / 86_400;
                    return new OverdueRow(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class),
                            rs.getString("full_name"), rs.getString("title"), rs.getString("barcode"), due, days,
                            days * perDay);
                }).list();
    }

    @GetMapping("/fines")
    List<FineRow> fines(@RequestParam(defaultValue = "true") boolean unpaid) {
        audit.log("REPORT_VIEW", "fines", "OK");
        return jdbc.sql("""
                        select f.id, m.id as member_id, m.full_name, f.amount_vnd, f.assessed_at, f.paid_at
                        from fine f join member m on m.id = f.member_id
                        where (:all or f.paid_at is null) order by f.assessed_at desc, f.id limit 500""")
                .param("all", !unpaid)
                .query((rs, n) -> new FineRow(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class),
                        rs.getString("full_name"), rs.getInt("amount_vnd"), instant(rs, "assessed_at"),
                        instant(rs, "paid_at")))
                .list();
    }

    @GetMapping("/popular-titles")
    List<TitleCount> popular(@RequestParam(defaultValue = "30") int days) {
        return jdbc.sql("""
                        select t.id, t.title, count(*) as loans
                        from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                        where l.status in ('BORROWED', 'RETURNED', 'LOST') and l.out_at >= :since
                        group by t.id, t.title order by loans desc, t.title limit 20""")
                .param("since", since(days))
                .query((rs, n) -> new TitleCount(rs.getObject("id", UUID.class), rs.getString("title"), rs.getLong("loans")))
                .list();
    }

    /** Members who turned their reading history off are left out. */
    @GetMapping("/active-members")
    List<MemberCount> activeMembers(@RequestParam(defaultValue = "30") int days) {
        OffsetDateTime since = since(days);
        audit.log("REPORT_VIEW", "active-members", "OK");
        return jdbc.sql("""
                        select m.id, m.full_name, count(*) as loans
                        from loan l join member m on m.id = l.member_id
                        where l.status in ('BORROWED', 'RETURNED', 'LOST') and l.out_at >= :since and m.history_enabled
                        group by m.id, m.full_name order by loans desc, m.full_name limit 20""")
                .param("since", since)
                .query((rs, n) -> new MemberCount(rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getLong("loans")))
                .list();
    }

    private OffsetDateTime since(int days) {
        if (days < 1 || days > 365) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "days must be 1..365");
        }
        return odt(clock.instant().minus(Duration.ofDays(days)));
    }

    private static OffsetDateTime odt(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
