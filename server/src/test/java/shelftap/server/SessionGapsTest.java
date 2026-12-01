package shelftap.server;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.LoanService;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Tests behind the findings of security/standards-check.md (sections 2.2, 3.2 and 3.4). Each one states the behaviour
 * a current standard asks for. The two that fail today are `@Disabled` with the date; both were run enabled and failed.
 */
class SessionGapsTest extends IntegrationTest {
    @Autowired
    LoanService loanService;

    Res refresh(Session session, String refreshToken) throws Exception {
        return post("/api/auth/refresh", Map.of("refreshToken", refreshToken, "deviceId", session.device().toString()), null);
    }

    /**
     * Section 3.4: after the member turns history off, nothing should still tie the member to the book. The loan row
     * loses its member, but audit_log keeps (actor_id = member, target = loan id), and loan id leads to the copy and the title.
     */
    @Disabled("KNOWN GAP, run on 2026-12-01 and fails: audit_log keeps the member-to-loan link. Enable after the fix is agreed (security/standards-check.md).")
    @Test
    void turningHistoryOffLeavesNoAuditRowThatTiesTheMemberToTheBook() throws Exception {
        Account account = newMember();
        Session member = login(account);
        TitleFixture book = newTitle(1);
        Res loan = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access());
        assertEquals(201, loan.status());
        UUID loanId = UUID.fromString(loan.body().get("loanId").asString());
        loanService.checkIn(loanId);
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), member.access()).status());
        assertEquals(null, jdbc.sql("select member_id from loan where id = :id").param("id", loanId).query(UUID.class).optional().orElse(null),
                "the loan itself is unlinked");

        long stillLinked = jdbc.sql("""
                        select count(*) from audit_log a
                        join loan l on l.id::text = a.target
                        join copy c on c.id = l.copy_id
                        where a.actor_id = :member and a.action = 'LOAN_OUT' and c.title_id = :title""")
                .param("member", account.id().toString()).param("title", book.titleId()).query(Long.class).single();
        assertEquals(0, stillLinked, "audit_log still says which member borrowed which title");
    }

    /** Section 2.2 (ASVS 7.4.2): a suspended member must not be able to keep a session alive through refresh. */
    @Disabled("KNOWN GAP, run on 2026-12-01 and fails: refresh returns 200 for a suspended member. Enable after the fix is agreed (security/standards-check.md).")
    @Test
    void aSuspendedMemberCannotRefreshTheirSession() throws Exception {
        Account account = newMember();
        Session member = login(account);
        jdbc.sql("update member set status = 'SUSPENDED' where id = :id").param("id", account.id()).update();

        Res res = refresh(member, member.refresh());
        assertNotEquals(200, res.status(), "refresh still issues tokens to a suspended member");
    }

    /**
     * Section 3.2 (current behaviour, passes): every rotation grants a fresh 30 days, so a session used every 29 days
     * never ends. NIST SP 800-63B-4 asks for an overall timeout (at most 30 days is advised at AAL1) and ASVS 10.4.8 an
     * absolute expiry. When an absolute limit is added this test must change to expect the refresh after the limit to fail.
     */
    @Test
    void aSessionUsedEvery29DaysOutlivesThirtyDays() throws Exception {
        Session member = login(newMember());
        String refreshToken = member.refresh();
        for (int step = 1; step <= 3; step++) {
            clock.advance(Duration.ofDays(29));
            Res res = refresh(member, refreshToken);
            assertEquals(200, res.status(), "refresh after " + (step * 29) + " days");
            refreshToken = res.body().get("refreshToken").asString();
        }
    }
}
