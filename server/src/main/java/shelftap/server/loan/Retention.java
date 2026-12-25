package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.LoginAttemptRepository;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.card.CardChallengeRepository;
import shelftap.server.cccd.CccdChallengeRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.requestlog.RequestLogStore;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Data minimisation and de-identification (Law 91/2025/QH15 Điều 2 khoản 11). A returned loan loses its member link after the retention period, or at once when the
 * member turns history off. Loans with an unpaid fine keep the link. Also expires reservation holds and purges spent auth rows.
 */
@Component
public class Retention {
    /** A returned loan, still linked to a member, with no unpaid fine hanging on it. */
    private static final String ELIGIBLE = """
            returned_at is not null and returned_at <= :cutoff and member_id is not null
            and not exists (select 1 from fine f where f.loan_id = loan.id and f.paid_at is null)""";

    private final JdbcClient jdbc;
    private final ReservationService reservations;
    private final CardChallengeRepository challenges;
    private final CccdChallengeRepository cccdChallenges;
    private final LoginAttemptRepository attempts;
    private final RefreshTokenRepository refreshTokens;
    private final Clock clock;
    private final ShelfTapProperties props;
    private final LossStore losses;
    private final AuditService audit;

    Retention(JdbcClient jdbc, ReservationService reservations, CardChallengeRepository challenges,
              CccdChallengeRepository cccdChallenges, LoginAttemptRepository attempts, RefreshTokenRepository refreshTokens, Clock clock, ShelfTapProperties props,
              LossStore losses, AuditService audit) {
        this.losses = losses;
        this.audit = audit;
        this.jdbc = jdbc;
        this.reservations = reservations;
        this.challenges = challenges;
        this.cccdChallenges = cccdChallenges;
        this.attempts = attempts;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
        this.props = props;
    }


    /** The actions about one loan, whose target is the loan id. */
    private static final String LOAN_ACTIONS = "('LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN', 'LOAN_REPORT', 'LOAN_REPORT_WITHDRAW')";

    /**
     * Audit rows of loan actions say who borrowed which loan id. Once the loan loses its member, the rows lose who and where
     * (actor, IP, device) too; the event itself stays. Only these columns of these actions can be cleared (V2 migration).
     */
    private static final String SCRUB_AUDIT = "update audit_log set actor_id = null, ip = null, device_id = null "
            + "where action in " + LOAN_ACTIONS + " and (actor_id is not null or ip is not null or device_id is not null) "
            + "and target in (select loan.id::text from loan where ";

    /** Actions whose actor is the member reading: borrowing and reserving, including refused attempts. */
    private static final String READING_ACTIONS = "('LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN', 'LOAN_REPORT', 'LOAN_REPORT_WITHDRAW', 'RESERVE', 'RESERVE_CANCEL')";

    /** Actions whose target is a member (or staff) id, or names one: the masked CCCD of a chip login. */
    private static final String MEMBER_TARGET_ACTIONS = "('LOGIN', 'STAFF_LOGIN', 'PASSWORD_CHANGE', 'PRIVACY_CHANGE', 'MEMBER_REGISTER', 'MEMBER_STATUS', 'SESSION_REVOKE_OTHERS', 'SESSION_REVOKE_STAFF', 'CCCD_AUTH', 'TICKETS_VIEW', 'MEMBER_BILLS_VIEW', 'MEMBER_PAYMENTS_VIEW', 'WALLET_REFUND', 'BILLS_PAY')";

    /** History off: the member's own borrowing and reserving rows lose who and where, refused attempts included. */
    @Transactional
    public int scrubReadingAuditOf(UUID memberId) {
        jdbc.sql("update request_log set actor_id = null, device_id = null, device_name = null, ip = null "
                        + "where actor_type = 'MEMBER' and actor_id = :m and method || ' ' || route in (:reading)")
                .param("m", memberId).param("reading", RequestLogStore.READING).update();
        return jdbc.sql("update audit_log set actor_id = null, ip = null, device_id = null where actor_id = :m and action in " + READING_ACTIONS)
                .param("m", memberId.toString()).update();
    }

    /**
     * After the audit retention period every row loses actor, IP, device and a member-id target; the event stays. The target is
     * cleared only for actions whose target is a member id (the other targets are card, loan or title ids).
     */
    @Transactional
    public int scrubAuditOlderThan(Instant cutoff) {
        var at = LoanViews.odt(cutoff);
        int rows = jdbc.sql("update audit_log set actor_id = null, ip = null, device_id = null "
                        + "where at < :cutoff and at < now() - interval '30 days' and (actor_id is not null or ip is not null or device_id is not null)")
                .param("cutoff", at).update();
        rows += jdbc.sql("update audit_log set actor_id = null, ip = null, device_id = null, target = null "
                        + "where at < :cutoff and at < now() - interval '30 days' and target is not null and action in " + MEMBER_TARGET_ACTIONS)
                .param("cutoff", at).update();
        return rows;
    }

    /** For one loan that is being unlinked right now (a return with history off). */
    @Transactional
    public void scrubAuditOf(UUID loanId) {
        jdbc.sql("update audit_log set actor_id = null, ip = null, device_id = null "
                + "where action in " + LOAN_ACTIONS + " and target = :loan")
                .param("loan", loanId.toString()).update();
    }

    /**
     * `memberId` null means every member. Paid fines lose their loan link too, so the book cannot be recovered through them,
     * and the audit rows of those loans lose their actor, IP and device. Denied attempts (target is a tag) and reservation audit rows
     * are not touched. Closed reservations placed before {@code cutoff} are deleted, the ticket of a cancelled or expired one with
     * them (the ticket of a fulfilled one is the loan's by now).
     */
    @Transactional
    public int anonymise(UUID memberId, Instant cutoff) {
        String scope = memberId == null ? "" : " and member_id = :member";
        JdbcClient.StatementSpec detach = jdbc.sql("update fine set loan_id = null where loan_id in (select loan.id from loan where "
                + ELIGIBLE + scope + ")").param("cutoff", LoanViews.odt(cutoff));
        JdbcClient.StatementSpec unlink = jdbc.sql("update loan set member_id = null where " + ELIGIBLE + scope)
                .param("cutoff", LoanViews.odt(cutoff));
        JdbcClient.StatementSpec scrub = jdbc.sql(SCRUB_AUDIT + ELIGIBLE + scope + ")")
                .param("cutoff", LoanViews.odt(cutoff));
        if (memberId != null) {
            detach = detach.param("member", memberId);
            scrub = scrub.param("member", memberId);
            unlink = unlink.param("member", memberId);
        }
        JdbcClient.StatementSpec tickets = jdbc.sql("update ticket set created_at = loan.out_at from loan where loan.id = ticket.loan_id and "
                + ELIGIBLE + scope).param("cutoff", LoanViews.odt(cutoff));
        if (memberId != null) {
            tickets = tickets.param("member", memberId);
        }
        tickets.update(); // a reservation's time on the ticket would still point at its member (TicketStore)
        JdbcClient.StatementSpec closed = jdbc.sql("delete from reservation where status in ('CANCELLED', 'EXPIRED', 'FULFILLED') "
                + "and placed_at <= :cutoff" + scope).param("cutoff", LoanViews.odt(cutoff));
        if (memberId != null) {
            closed = closed.param("member", memberId);
        }
        closed.update();
        detach.update();
        scrub.update(); // before the unlink: ELIGIBLE needs member_id to still be set
        return unlink.update();
    }

    @Scheduled(fixedDelayString = "${shelftap.maintenance-interval:PT1H}", initialDelayString = "PT5M")
    @Transactional
    public void run() {
        Instant now = clock.instant();
        anonymise(null, now.minus(props.privacy().historyRetention()));
        reservations.expireHolds();
        for (UUID loanId : losses.reportLost(now.minus(props.loan().suspectLostAfter()), now)) {
            audit.log(AuditService.Actor.SYSTEM, null, "LOAN_REPORT", loanId.toString(), "OK");
        }
        reservations.holdFreeCopiesEverywhere();
        purgeSpentAuthRows(now);
        scrubAuditOlderThan(now.minus(props.privacy().auditRetention()));
        jdbc.sql("delete from request_log where at < :cutoff").param("cutoff", LoanViews.odt(now.minus(props.requestLog().retention()))).update();
    }

    private void purgeSpentAuthRows(Instant now) {
        challenges.purgeExpired(now.minus(Duration.ofDays(1)));
        cccdChallenges.purgeExpired(now.minus(Duration.ofDays(1)));
        attempts.purgeBefore(now.minus(props.auth().lockoutWindow()));
        refreshTokens.purgeExpired(now.minus(Duration.ofDays(7)));
        jdbc.sql("delete from idempotency_key where created_at < :cutoff").param("cutoff", LoanViews.odt(now.minus(Duration.ofHours(48)))).update();
    }
}
