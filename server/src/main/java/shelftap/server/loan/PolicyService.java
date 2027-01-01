package shelftap.server.loan;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;

import java.time.Clock;
import java.time.ZoneOffset;

/** The loan terms in force: the admin's row if there is one, else the configured defaults. */
@Service
public class PolicyService {
    public record Terms(int days, int maxLoans, int maxRenewals, int finePerDayVnd) {
    }

    private final Terms defaults;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;

    @Autowired
    PolicyService(ShelfTapProperties props, JdbcClient jdbc, AuditService audit, Clock clock) {
        ShelfTapProperties.Loan l = props.loan();
        this.defaults = new Terms(l.days(), l.maxLoans(), l.maxRenewals(), l.finePerDayVnd());
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    private PolicyService(Terms fixed) {
        this.defaults = fixed;
        this.jdbc = null;
        this.audit = null;
        this.clock = null;
    }

    /** Terms that never change, for tests without a database. */
    static PolicyService fixed(ShelfTapProperties.Loan l) {
        return new PolicyService(new Terms(l.days(), l.maxLoans(), l.maxRenewals(), l.finePerDayVnd()));
    }

    public Terms current() {
        if (jdbc == null) {
            return defaults;
        }
        return jdbc.sql("select days, max_loans, max_renewals, fine_per_day_vnd from loan_policy where id = 1")
                .query((rs, n) -> new Terms(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)))
                .optional().orElse(defaults);
    }

    /** Applies to loans opened or charged from now on; due dates already given stay. */
    @Transactional
    public Terms update(Terms t) {
        jdbc.sql("""
                        insert into loan_policy (id, days, max_loans, max_renewals, fine_per_day_vnd, updated_at)
                        values (1, :days, :loans, :renewals, :fine, :at)
                        on conflict (id) do update set days = :days, max_loans = :loans, max_renewals = :renewals,
                            fine_per_day_vnd = :fine, updated_at = :at""")
                .param("days", t.days()).param("loans", t.maxLoans()).param("renewals", t.maxRenewals())
                .param("fine", t.finePerDayVnd()).param("at", clock.instant().atOffset(ZoneOffset.UTC)).update();
        audit.log("POLICY_UPDATE", "loan", "OK");
        return t;
    }
}
