package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The `loan_report` table: a book on loan reported lost or damaged. At most one OPEN per loan; only the desk acts on it. */
@Component
public class LossStore {
    /** `LossReport` of API.md. */
    public record Report(String kind, String source, Instant reportedAt) {
    }

    private final JdbcClient jdbc;

    LossStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Report> open(UUID loanId) {
        return jdbc.sql("select kind, source, reported_at from loan_report where loan_id = :loan and status = 'OPEN'")
                .param("loan", loanId)
                .query((rs, n) -> new Report(rs.getString("kind"), rs.getString("source"), rs.getTimestamp("reported_at").toInstant()))
                .optional();
    }

    /** The caller holds the loan's row lock and found no open report. */
    void add(UUID loanId, String kind, Instant at) {
        jdbc.sql("insert into loan_report (loan_id, kind, source, reported_at, status) values (:loan, :kind, 'MEMBER', :at, 'OPEN')")
                .param("loan", loanId).param("kind", kind).param("at", LoanViews.odt(at)).update();
    }

    void close(UUID loanId, Instant at) {
        jdbc.sql("update loan_report set status = 'CLOSED', closed_at = :at where loan_id = :loan and status = 'OPEN'")
                .param("loan", loanId).param("at", LoanViews.odt(at)).update();
    }

    /**
     * Loans overdue since before {@code cutoff} that never had a SYSTEM report get one, unless a report is open. A loan being
     * returned right now is skipped (its row is locked); returns the loans marked.
     */
    List<UUID> reportLost(Instant cutoff, Instant now) {
        return jdbc.sql("""
                        insert into loan_report (loan_id, kind, source, reported_at, status)
                        select l.id, 'LOST', 'SYSTEM', :now, 'OPEN' from loan l
                         where l.returned_at is null and l.due_at < :cutoff
                           and not exists (select 1 from loan_report p where p.loan_id = l.id and (p.source = 'SYSTEM' or p.status = 'OPEN'))
                           for update of l skip locked
                        on conflict do nothing
                        returning loan_id""")
                .param("now", LoanViews.odt(now)).param("cutoff", LoanViews.odt(cutoff)).query(UUID.class).list();
    }
}
