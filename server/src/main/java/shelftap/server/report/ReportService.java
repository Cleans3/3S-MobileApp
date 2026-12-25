package shelftap.server.report;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.web.PageDto;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Staff read views over loans and fines: plain SQL, every value a bind parameter. Each read is audited (it exposes member names). */
@Service
public class ReportService {
    public enum FineStatus { UNPAID, PAID, ALL }

    /** `FineRow` of API.md. memberId, fullName and title are null once the member or the loan link is gone. */
    public record FineRow(UUID fineId, UUID loanId, UUID memberId, String fullName, String title, int amountVnd, Instant paidAt, String kind) {
    }

    public record OverdueRow(UUID loanId, UUID memberId, String fullName, String title, String barcode, Instant dueAt, int daysOverdue) {
    }

    public record PopularRow(UUID titleId, String title, long loans) {
    }

    public record ActiveRow(UUID memberId, String fullName, long loans) {
    }

    /** `Policy` of API.md: what the server is configured with, read only. */
    public record Policy(int loanDays, int maxLoans, int maxRenewals, int finePerDayVnd, long annualFeeBaseVnd,
                         Map<Member.Discount, Integer> discountPercent, Map<String, Long> annualFeeVnd,
                         int replacementDefaultVnd, int minorDamagePercent) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AuditService audit;
    private final ShelfTapProperties props;

    ReportService(JdbcClient jdbc, Clock clock, AuditService audit, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.audit = audit;
        this.props = props;
    }

    /** Unpaid first, then newest assessed. */
    @Transactional
    public PageDto<FineRow> fines(FineStatus status, int page, int size) {
        String where = " where (:status = 'ALL' or (:status = 'UNPAID' and f.paid_at is null) or (:status = 'PAID' and f.paid_at is not null))";
        long total = jdbc.sql("select count(*) from fine f" + where).param("status", status.name()).query(Long.class).single();
        List<FineRow> items = jdbc.sql("""
                        select f.id, f.loan_id, f.member_id, m.full_name, t.title, f.amount_vnd, f.paid_at, f.kind
                        from fine f left join member m on m.id = f.member_id
                          left join loan l on l.id = f.loan_id
                          left join copy c on c.id = l.copy_id
                          left join title t on t.id = c.title_id""" + where + """

                        order by (f.paid_at is null) desc, f.assessed_at desc, f.id
                        limit :size offset :offset""")
                .param("status", status.name()).param("size", size).param("offset", (long) page * size)
                .query((rs, n) -> new FineRow(rs.getObject("id", UUID.class), rs.getObject("loan_id", UUID.class),
                        rs.getObject("member_id", UUID.class), rs.getString("full_name"), rs.getString("title"),
                        rs.getInt("amount_vnd"), instant(rs.getObject("paid_at", OffsetDateTime.class)), rs.getString("kind")))
                .list();
        audit.log("FINES_VIEW", status.name(), "OK");
        return new PageDto<>(items, page, size, total);
    }

    /** Open loans past their due time. Days are rounded up, as the fine at return is. */
    @Transactional
    public List<OverdueRow> overdue() {
        Instant now = clock.instant();
        List<OverdueRow> rows = jdbc.sql("""
                        select l.id, l.member_id, m.full_name, t.title, c.barcode, l.due_at
                        from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                          left join member m on m.id = l.member_id
                        where l.returned_at is null and l.due_at < :now
                        order by l.due_at, l.id""")
                .param("now", utc(now))
                .query((rs, n) -> {
                    Instant due = rs.getObject("due_at", OffsetDateTime.class).toInstant();
                    return new OverdueRow(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class), rs.getString("full_name"),
                            rs.getString("title"), rs.getString("barcode"), due,
                            Math.toIntExact((Duration.between(due, now).toSeconds() + 86_399) / 86_400));
                }).list();
        audit.log("REPORT_VIEW", "overdue", "OK");
        return rows;
    }

    @Transactional
    public List<PopularRow> popular(int days, int limit) {
        List<PopularRow> rows = jdbc.sql("""
                        select t.id, t.title, count(*) as loans
                        from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
                        where l.out_at >= :since
                        group by t.id, t.title
                        order by loans desc, t.title, t.id
                        limit :limit""")
                .param("since", utc(clock.instant().minus(Duration.ofDays(days)))).param("limit", limit)
                .query((rs, n) -> new PopularRow(rs.getObject("id", UUID.class), rs.getString("title"), rs.getLong("loans"))).list();
        audit.log("REPORT_VIEW", "popular", "OK");
        return rows;
    }

    /** Only loans still linked to a member count: a member with history off has no link on returned loans, so is undercounted. */
    @Transactional
    public List<ActiveRow> activeMembers(int days, int limit) {
        List<ActiveRow> rows = jdbc.sql("""
                        select m.id, m.full_name, count(*) as loans
                        from loan l join member m on m.id = l.member_id
                        where l.out_at >= :since
                        group by m.id, m.full_name
                        order by loans desc, m.full_name, m.id
                        limit :limit""")
                .param("since", utc(clock.instant().minus(Duration.ofDays(days)))).param("limit", limit)
                .query((rs, n) -> new ActiveRow(rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getLong("loans"))).list();
        audit.log("REPORT_VIEW", "active-members", "OK");
        return rows;
    }

    public Policy policy() {
        Map<String, Long> fees = new LinkedHashMap<>();
        for (Member.Type type : Member.Type.values()) {
            fees.put(type.name(), props.fees().annualFor(Member.Discount.of(type)));
        }
        ShelfTapProperties.Loan loan = props.loan();
        Map<Member.Discount, Integer> percent = new EnumMap<>(props.fees().discountPercent());
        return new Policy(loan.days(), loan.maxLoans(), loan.maxRenewals(), loan.finePerDayVnd(), props.fees().annualBaseVnd(), percent, fees,
                loan.replacementDefaultVnd(), loan.minorDamagePercent());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
