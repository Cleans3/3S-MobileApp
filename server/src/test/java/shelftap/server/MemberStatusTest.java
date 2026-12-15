package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Staff suspends and reactivates a member (API.md, Staff section). */
class MemberStatusTest extends IntegrationTest {
    Res setStatus(Session staff, UUID member, String status) throws Exception {
        return put("/api/members/" + member + "/status", Map.of("status", status), staff.access());
    }

    @Test
    void suspendingEndsEverySessionAtOnceAndRefreshFails() throws Exception {
        Account member = newMember();
        Session phone = login(member);
        Session tablet = login(member);
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));

        assertEquals(204, setStatus(staff, member.id(), "SUSPENDED").status());

        assertEquals(401, get("/api/me", phone.access()).status());
        assertEquals(401, get("/api/me", tablet.access()).status());
        assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", phone.refresh(), "deviceId", phone.device().toString()), null).code());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'MEMBER_STATUS' and outcome = 'SUSPENDED' and target = :t and actor_type = 'STAFF'")
                .param("t", member.id().toString()).query(Long.class).single(), "the audit row names the staff account");
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'SESSION_REVOKE_STAFF' and outcome = 'OK_2' and target = :t")
                .param("t", member.id().toString()).query(Long.class).single());
    }

    @Test
    void aSuspendedMemberCanLogInButCannotBorrowAndIsServedAgainWhenReactivated() throws Exception {
        Account member = newMember();
        Session staff = staffLogin(newStaff(Staff.Role.ADMIN));
        TitleFixture book = newTitle(1);
        assertEquals(204, setStatus(staff, member.id(), "SUSPENDED").status());

        Session again = login(member);
        assertEquals("SUSPENDED", get("/api/me", again.access()).body().get("status").asString());
        Res refused = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), again.access());
        assertEquals(403, refused.status());
        assertEquals("FORBIDDEN", refused.code());

        assertEquals(204, setStatus(staff, member.id(), "ACTIVE").status());
        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(0)), again.access()).status(), "reactivating needs no new login");
    }

    @Test
    void anUnknownMemberABadStatusAndAMemberTokenAreRefused() throws Exception {
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        assertEquals("NOT_FOUND", setStatus(staff, UUID.randomUUID(), "SUSPENDED").code());
        assertEquals("VALIDATION_FAILED", setStatus(staff, newMember().id(), "BANNED").code());

        Session member = login(newMember());
        assertEquals(403, setStatus(member, UUID.randomUUID(), "SUSPENDED").status());
    }
}
