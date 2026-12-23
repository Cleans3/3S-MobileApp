package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GET /api/staff/me and the ADMIN-only staff account routes. */
class StaffAdminTest extends IntegrationTest {
    static final String STRONG = "plum-lantern-orbit-42";

    Account adminAccount;
    Session admin;
    Account librarianAccount;
    Session librarian;

    @BeforeEach
    void sessions() throws Exception {
        adminAccount = newStaff(Staff.Role.ADMIN);
        admin = staffLogin(adminAccount);
        librarianAccount = newStaff(Staff.Role.LIBRARIAN);
        librarian = staffLogin(librarianAccount);
    }

    long audit(String action, String target) {
        return jdbc.sql("select count(*) from audit_log where action = :a and target = :t")
                .param("a", action).param("t", target).query(Long.class).single();
    }

    String create(String username, Staff.Role role) throws Exception {
        Res res = post("/api/staff", Map.of("username", username, "email", staffMail(), "password", STRONG, "role", role.name()), admin.access());
        assertEquals(201, res.status(), res.body().toString());
        return res.body().get("staffId").asString();
    }

    @Test
    void meReturnsTheCaller() throws Exception {
        for (Account account : new Account[]{adminAccount, librarianAccount}) {
            Session s = account == adminAccount ? admin : librarian;
            Res res = get("/api/staff/me", s.access());
            assertEquals(200, res.status());
            assertEquals(account.id().toString(), res.body().get("staffId").asString());
            assertEquals(account.email(), res.body().get("username").asString());
            assertEquals(account == adminAccount ? "ADMIN" : "LIBRARIAN", res.body().get("role").asString());
        }
        assertEquals(401, get("/api/staff/me", null).status());
        assertEquals(403, get("/api/staff/me", login(newMember()).access()).status());
    }

    @Test
    void aLibrarianGetsForbiddenOnEveryAdminRoute() throws Exception {
        String id = librarianAccount.id().toString();
        assertEquals(403, get("/api/staff", librarian.access()).status());
        assertEquals("FORBIDDEN", get("/api/staff", librarian.access()).code());
        assertEquals(403, post("/api/staff", Map.of("username", "nobody-x", "email", staffMail(), "password", STRONG, "role", "LIBRARIAN"), librarian.access()).status());
        assertEquals(403, put("/api/staff/" + id, Map.of("role", "ADMIN", "active", true), librarian.access()).status());
        assertEquals(403, post("/api/staff/" + id + "/password", Map.of("password", STRONG), librarian.access()).status());
        assertEquals(401, get("/api/staff", null).status());
    }

    @Test
    void createListAndLogIn() throws Exception {
        String name = "Clerk." + randomHex(4);
        String id = create(name, Staff.Role.LIBRARIAN);
        assertEquals(1, audit("STAFF_CREATE", id));

        Res list = get("/api/staff", admin.access());
        assertEquals(200, list.status());
        boolean found = false;
        String previous = "";
        for (JsonNode s : list.body()) {
            String username = s.get("username").asString().toLowerCase();
            assertTrue(previous.compareTo(username) <= 0, "ordered by username");
            previous = username;
            if (s.get("staffId").asString().equals(id)) {
                found = true;
                assertEquals("LIBRARIAN", s.get("role").asString());
                assertTrue(s.get("active").asBoolean());
                assertFalse(s.get("createdAt").isNull());
                assertFalse(s.has("passwordHash"));
            }
        }
        assertTrue(found);

        Res login = post("/api/staff/login", Map.of("username", name, "email", staffMail(), "password", STRONG, "deviceId", UUID.randomUUID().toString()), null);
        assertEquals(200, login.status());
    }

    @Test
    void createRefusesDuplicatesWeakPasswordsAndBadInput() throws Exception {
        String name = "dup-" + randomHex(4);
        create(name, Staff.Role.LIBRARIAN);
        Res dup = post("/api/staff", Map.of("username", name.toUpperCase(), "email", staffMail(), "password", STRONG, "role", "ADMIN"), admin.access());
        assertEquals(409, dup.status());
        assertEquals("CONFLICT", dup.code());

        Res weak = post("/api/staff", Map.of("username", "weak-" + randomHex(4), "email", staffMail(), "password", "qwertyuiopasdfghjkl", "role", "ADMIN"), admin.access());
        assertEquals(400, weak.status());
        assertEquals("PASSWORD_TOO_WEAK", weak.code());
        assertEquals("VALIDATION_FAILED", post("/api/staff", Map.of("username", "short-" + randomHex(4), "email", staffMail(), "password", "tooshrt", "role", "ADMIN"), admin.access()).code());
        assertEquals(400, post("/api/staff", Map.of("username", "has space", "email", staffMail(), "password", STRONG, "role", "ADMIN"), admin.access()).status());
        assertEquals(400, post("/api/staff", Map.of("username", "role-" + randomHex(4), "email", staffMail(), "password", STRONG, "role", "ROOT"), admin.access()).status());
    }

    @Test
    void deactivatingEndsTheSessionsAndBlocksLoginUntilReactivated() throws Exception {
        String name = "gone-" + randomHex(4);
        String id = create(name, Staff.Role.LIBRARIAN);
        Session victim = staffLogin(new Account(UUID.fromString(id), name, STRONG));
        assertEquals(200, get("/api/staff/me", victim.access()).status());

        Res off = put("/api/staff/" + id, Map.of("role", "LIBRARIAN", "active", false), admin.access());
        assertEquals(200, off.status());
        assertFalse(off.body().get("active").asBoolean());
        assertEquals(401, get("/api/staff/me", victim.access()).status());
        assertEquals(401, post("/api/staff/login", Map.of("username", name, "email", staffMail(), "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals(1, audit("STAFF_EDIT", id));

        Res on = put("/api/staff/" + id, Map.of("role", "LIBRARIAN", "active", true), admin.access());
        assertTrue(on.body().get("active").asBoolean());
        assertEquals(200, post("/api/staff/login", Map.of("username", name, "email", staffMail(), "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
    }

    @Test
    void aRoleChangeEndsTheSessionsToo() throws Exception {
        String name = "boss-" + randomHex(4);
        String id = create(name, Staff.Role.ADMIN);
        jdbc.sql("update staff set must_change_password = false where id = :id").param("id", UUID.fromString(id)).update(); // this test is about roles, not the forced change
        Session other = staffLogin(new Account(UUID.fromString(id), name, STRONG));
        assertEquals(200, get("/api/staff", other.access()).status());
        Res demoted = put("/api/staff/" + id, Map.of("role", "LIBRARIAN", "active", true), admin.access());
        assertEquals(200, demoted.status());
        assertEquals("LIBRARIAN", demoted.body().get("role").asString());
        assertEquals(401, get("/api/staff", other.access()).status());
        Session again = staffLogin(new Account(UUID.fromString(id), name, STRONG));
        assertEquals(403, get("/api/staff", again.access()).status());
    }

    @Test
    void anAdminCannotDemoteOrDeactivateItself() throws Exception {
        String id = adminAccount.id().toString();
        Res demote = put("/api/staff/" + id, Map.of("role", "LIBRARIAN", "active", true), admin.access());
        assertEquals(409, demote.status());
        assertEquals("CONFLICT", demote.code());
        assertEquals(409, put("/api/staff/" + id, Map.of("role", "ADMIN", "active", false), admin.access()).status());
        // nothing changed, and an unchanged edit of itself is fine and keeps the session
        assertEquals(200, put("/api/staff/" + id, Map.of("role", "ADMIN", "active", true), admin.access()).status());
        assertEquals(200, get("/api/staff/me", admin.access()).status());
        assertEquals(404, put("/api/staff/" + UUID.randomUUID(), Map.of("role", "ADMIN", "active", true), admin.access()).status());
        assertEquals(400, put("/api/staff/" + id, Map.of("role", "ADMIN"), admin.access()).status());
    }

    @Test
    void passwordResetEndsSessionsAndTakesAnyPassword() throws Exception {
        String name = "reset-" + randomHex(4);
        String id = create(name, Staff.Role.LIBRARIAN);
        Session victim = staffLogin(new Account(UUID.fromString(id), name, STRONG));

        assertEquals("VALIDATION_FAILED", post("/api/staff/" + id + "/password", Map.of("password", " "), admin.access()).code());
        assertEquals("VALIDATION_FAILED", post("/api/staff/" + id + "/password", Map.of("password", "x".repeat(129)), admin.access()).code());
        assertEquals(200, get("/api/staff/me", victim.access()).status());

        String fresh = "1";
        assertEquals(204, post("/api/staff/" + id + "/password", Map.of("password", fresh), admin.access()).status());
        assertEquals(401, get("/api/staff/me", victim.access()).status());
        assertEquals(401, post("/api/staff/login", Map.of("username", name, "email", staffMail(), "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals(200, post("/api/staff/login", Map.of("username", name, "email", staffMail(), "password", fresh, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals(1, audit("STAFF_PASSWORD", id));
        assertEquals(404, post("/api/staff/" + UUID.randomUUID() + "/password", Map.of("password", fresh), admin.access()).status());
    }

    @Test
    void anAdminSetsAMemberPasswordWithoutRules() throws Exception {
        Account member = newMember(true, shelftap.server.member.Member.Status.ACTIVE);
        Session phone = login(member);
        String path = "/api/members/" + member.id() + "/password";

        assertEquals(403, post(path, Map.of("password", "1"), librarian.access()).status());
        assertEquals("VALIDATION_FAILED", post(path, Map.of("password", ""), admin.access()).code());
        assertEquals(204, post(path, Map.of("password", "1"), admin.access()).status());
        assertEquals(401, get("/api/me", phone.access()).status());

        Session after = login(new Account(member.id(), member.email(), "1"));
        assertFalse(get("/api/me", after.access()).body().get("mustChangePassword").asBoolean());
        assertEquals(1, audit("MEMBER_PASSWORD", member.id().toString()));
        assertEquals(404, post("/api/members/" + UUID.randomUUID() + "/password", Map.of("password", "1"), admin.access()).status());
    }
}
