package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import shelftap.server.loan.LoanService;
import shelftap.server.loan.Retention;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests behind the findings of security/standards-check.md (sections 2.2, 3.2 and 3.4). Each one states the behaviour
 * a current standard asks for. The first two failed before the fixes (2026-12-01) and pass now; the last one documents a
 * gap that is still open.
 */
class SessionGapsTest extends IntegrationTest {
    @Autowired
    LoanService loanService;
    @Autowired
    Retention retention;

    Res refresh(Session session, String refreshToken) throws Exception {
        return post("/api/auth/refresh", Map.of("refreshToken", refreshToken, "deviceId", session.device().toString()), null);
    }

    /**
     * Section 3.4: after the member turns history off, nothing should still tie the member to the book. The loan row
     * loses its member, but audit_log keeps (actor_id = member, target = loan id), and loan id leads to the copy and the title.
     */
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
    @Test
    void aSuspendedMemberCannotRefreshTheirSession() throws Exception {
        Account account = newMember();
        Session member = login(account);
        jdbc.sql("update member set status = 'SUSPENDED' where id = :id").param("id", account.id()).update();

        Res res = refresh(member, member.refresh());
        assertNotEquals(200, res.status(), "refresh still issues tokens to a suspended member");
    }

    /** The family of a suspended member is revoked, so the access token is the only thing left and it ends within 15 minutes. */
    @Test
    void aSuspendedMembersRefreshRevokesTheWholeFamily() throws Exception {
        Account account = newMember();
        Session member = login(account);
        jdbc.sql("update member set status = 'SUSPENDED' where id = :id").param("id", account.id()).update();

        Res res = refresh(member, member.refresh());
        assertEquals(401, res.status());
        assertEquals("TOKEN_INVALID", res.code());
        jdbc.sql("update member set status = 'ACTIVE' where id = :id").param("id", account.id()).update();
        assertEquals("TOKEN_INVALID", refresh(member, member.refresh()).code(), "reactivating does not bring the revoked session back");
    }

    /** The log keeps the event, drops who and where. */
    @Test
    void theAuditRowOfAnUnlinkedLoanKeepsTheEventButNotTheMemberTheIpOrTheDevice() throws Exception {
        Account account = newMember();
        Session member = login(account);
        TitleFixture book = newTitle(1);
        UUID loanId = UUID.fromString(post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access()).body().get("loanId").asString());
        var before = jdbc.sql("select actor_id, ip, device_id from audit_log where action = 'LOAN_OUT' and target = :t")
                .param("t", loanId.toString()).query().singleRow();
        assertNotEquals(null, before.get("actor_id"));
        assertNotEquals(null, before.get("device_id"));

        loanService.checkIn(loanId);
        put("/api/me/privacy", Map.of("historyEnabled", false), member.access());

        var after = jdbc.sql("select actor_type, actor_id, ip, device_id, outcome from audit_log where action = 'LOAN_OUT' and target = :t")
                .param("t", loanId.toString()).query().singleRow();
        assertEquals("OK", after.get("outcome"));
        assertEquals("MEMBER", after.get("actor_type"));
        assertEquals(null, after.get("actor_id"));
        assertEquals(null, after.get("ip"));
        assertEquals(null, after.get("device_id"));
    }

    /** A member with history already off: the return unlinks the loan and the audit rows in one step. */
    @Test
    void returningWithHistoryOffScrubsTheAuditRowsOfThatLoanAtOnce() throws Exception {
        Account account = newMember();
        Session member = login(account);
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), member.access()).status());
        TitleFixture book = newTitle(1);
        UUID loanId = UUID.fromString(post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access()).body().get("loanId").asString());
        assertEquals(1, linkedAuditRows(account, loanId), "while the loan is out it is linked");

        loanService.checkIn(loanId);
        assertEquals(0, linkedAuditRows(account, loanId));
    }

    /** The retention job and history-off share one path, and it only touches the member it was asked about. */
    @Test
    void retentionScrubsOnlyTheLoansItUnlinks() throws Exception {
        Account first = newMember();
        Account second = newMember();
        UUID firstLoan = borrowAndReturn(first);
        UUID secondLoan = borrowAndReturn(second);

        retention.anonymise(first.id(), clock.instant().plusSeconds(60));

        assertEquals(0, linkedAuditRows(first, firstLoan));
        assertEquals(1, linkedAuditRows(second, secondLoan), "another member's rows stay");
    }

    /** The log is still append-only: only the three columns of loan actions can be cleared, and only to NULL. */
    @Test
    void theAuditLogStaysAppendOnlyForEverythingElse() throws Exception {
        Account account = newMember();
        Session member = login(account);
        UUID loanId = UUID.fromString(post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), member.access()).body().get("loanId").asString());

        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set actor_id = 'someone-else' where target = :t")
                .param("t", loanId.toString()).update(), "cannot rewrite who");
        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set outcome = 'DENIED_X', actor_id = null where target = :t")
                .param("t", loanId.toString()).update(), "cannot clear who and change what at once");
        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set actor_id = null where action = 'LOGIN' and actor_id = :a")
                .param("a", account.id().toString()).update(), "login rows are not loan actions");
        assertThrows(DataAccessException.class, () -> jdbc.sql("delete from audit_log where target = :t").param("t", loanId.toString()).update());
        assertTrue(jdbc.sql("select count(*) from audit_log where target = :t").param("t", loanId.toString()).query(Long.class).single() > 0);
    }

    UUID borrowAndReturn(Account account) throws Exception {
        Session session = login(account);
        UUID loanId = UUID.fromString(post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), session.access()).body().get("loanId").asString());
        loanService.checkIn(loanId);
        return loanId;
    }

    long linkedAuditRows(Account account, UUID loanId) {
        return jdbc.sql("select count(*) from audit_log where action = 'LOAN_OUT' and target = :t and actor_id = :a")
                .param("t", loanId.toString()).param("a", account.id().toString()).query(Long.class).single();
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
