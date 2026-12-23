package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2: short staff sessions, the 5-minute step-up with POST /api/staff/reauth, and the forced change of an admin-set password. */
class StaffSessionTest extends IntegrationTest {
    static final String STRONG = "plum-lantern-orbit-42";
    static final String NEXT = "amber-harbor-signal-77";

    Account adminAccount;
    Session admin;

    @BeforeEach
    void adminSession() throws Exception {
        adminAccount = newStaff(Staff.Role.ADMIN);
        admin = staffLogin(adminAccount);
    }

    Session refreshed(Session s) throws Exception {
        Res res = post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null);
        assertEquals(200, res.status(), res.body().toString());
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(), s.device(), res.body());
    }

    Res refreshAttempt(Session s) throws Exception {
        return post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null);
    }

    // --- 12 h idle, 24 h absolute ---

    @Test
    void aStaffRefreshTokenIdlesOutAfterTwelveHours() throws Exception {
        Session s = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        clock.advance(Duration.ofHours(13));
        Res res = refreshAttempt(s);
        assertEquals(401, res.status());
        assertEquals("TOKEN_INVALID", res.code());
    }

    @Test
    void aStaffSessionEndsTwentyFourHoursAfterTheLoginHoweverBusy() throws Exception {
        Session s = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        clock.advance(Duration.ofHours(11));
        s = refreshed(s);
        clock.advance(Duration.ofHours(11));
        s = refreshed(s); // 22 h after the login, active the whole time
        clock.advance(Duration.ofHours(3));
        assertEquals("TOKEN_INVALID", refreshAttempt(s).code(), "25 h after the login");
    }

    @Test
    void membersKeepTheirLongSessions() throws Exception {
        Session member = login(newMember());
        clock.advance(Duration.ofHours(25));
        assertEquals(200, refreshAttempt(member).status());
    }

    // --- step-up ---

    interface Call {
        Res run() throws Exception;
    }

    record Probe(String name, Call call) {
    }

    List<Probe> probes(String token, UUID someStaff, UUID someMember) {
        return List.of(
                probe("POST /api/staff", () -> post("/api/staff", Map.of("username", "new-" + randomHex(4), "email", staffMail(), "password", STRONG, "role", "LIBRARIAN"), token)),
                probe("PUT /api/staff/{id}", () -> put("/api/staff/" + someStaff, Map.of("role", "LIBRARIAN", "active", true), token)),
                probe("POST /api/staff/{id}/password", () -> post("/api/staff/" + someStaff + "/password", Map.of("password", NEXT), token)),
                probe("POST /api/members/{id}/password", () -> post("/api/members/" + someMember + "/password", Map.of("password", NEXT), token)),
                probe("POST /api/cards", () -> post("/api/cards", Map.of("memberId", someMember.toString()), token)),
                probe("PUT /api/cards/{id}/public-key", () -> put("/api/cards/0123456789ABCDEF/public-key", Map.of("modulus", "AAAA", "exponent", "AQAB"), token)),
                probe("POST /api/members/{id}/wallet/cash-topup", () -> post("/api/members/" + someMember + "/wallet/cash-topup", Map.of("amountVnd", 50_000), token)));
    }

    static Probe probe(String name, Call call) {
        return new Probe(name, call);
    }

    @Test
    void theDangerousActionsNeedALoginNoOlderThanFiveMinutes() throws Exception {
        Account other = newStaff(Staff.Role.LIBRARIAN);
        UUID member = newMember().id();
        clock.advance(Duration.ofMinutes(6));

        for (Probe p : probes(admin.access(), other.id(), member)) {
            Res res = p.call().run();
            assertEquals(403, res.status(), p.name());
            assertEquals("STEP_UP_REQUIRED", res.code(), p.name());
        }
        assertEquals(200, get("/api/staff", admin.access()).status(), "ordinary staff routes need no fresh login");
        assertEquals(200, get("/api/members", admin.access()).status());

        long authTime = claims(admin.access()).get("auth_time").asLong();
        Res reauth = post("/api/staff/reauth", Map.of("password", adminAccount.password()), admin.access());
        assertEquals(200, reauth.status(), reauth.body().toString());
        assertTrue(reauth.body().get("expiresIn").asLong() > 0);
        String fresh = reauth.body().get("accessToken").asString();
        assertTrue(claims(fresh).get("auth_time").asLong() > authTime, "a new auth_time");
        assertEquals(claims(admin.access()).get("sid").asString(), claims(fresh).get("sid").asString(), "the same session");

        for (Probe p : probes(fresh, other.id(), member)) {
            Res res = p.call().run();
            assertNotEquals("STEP_UP_REQUIRED", res.code(), p.name() + " " + res.body());
            assertNotEquals("TOKEN_INVALID", res.code(), p.name());
        }
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'STAFF_REAUTH' and outcome = 'OK' and actor_id = :a")
                .param("a", adminAccount.id().toString()).query(Long.class).single());

        clock.advance(Duration.ofMinutes(6));
        assertEquals("STEP_UP_REQUIRED", post("/api/cards", Map.of("memberId", member.toString()), fresh).code(), "and five minutes later it is stale again");
    }

    @Test
    void aTokenRefreshDoesNotRenewTheLoginTime() throws Exception {
        UUID member = newMember().id();
        clock.advance(Duration.ofMinutes(6));
        Session again = refreshed(admin);
        assertEquals(claims(admin.access()).get("auth_time").asLong(), claims(again.access()).get("auth_time").asLong());
        assertEquals("STEP_UP_REQUIRED", post("/api/members/" + member + "/wallet/cash-topup", Map.of("amountVnd", 50_000), again.access()).code());
    }

    @Test
    void aLibrarianNeedsItForCardsAndCashAndAMemberStaysForbidden() throws Exception {
        Session librarian = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        UUID member = newMember().id();
        Res asMember = post("/api/cards", Map.of("memberId", UUID.randomUUID().toString()), login(newMember()).access());
        assertEquals(403, asMember.status());
        assertEquals("FORBIDDEN", asMember.code());
        assertEquals(404, post("/api/cards", Map.of("memberId", UUID.randomUUID().toString()), librarian.access()).status(), "fresh: reaches the handler");
        clock.advance(Duration.ofMinutes(6));
        assertEquals("STEP_UP_REQUIRED", post("/api/cards", Map.of("memberId", member.toString()), librarian.access()).code());
        assertEquals("STEP_UP_REQUIRED", post("/api/members/" + member + "/wallet/cash-topup", Map.of("amountVnd", 50_000), librarian.access()).code());
    }

    @Test
    void aWrongPasswordAtReauthIsRefusedAndCountsTowardTheLockout() throws Exception {
        Account staff = newStaff(Staff.Role.LIBRARIAN);
        Session s = staffLogin(staff);
        for (int i = 0; i < 5; i++) {
            Res res = post("/api/staff/reauth", Map.of("password", "not the password at all"), s.access());
            assertEquals(401, res.status());
            assertEquals("INVALID_CREDENTIALS", res.code());
        }
        assertEquals("ACCOUNT_LOCKED", post("/api/staff/reauth", Map.of("password", staff.password()), s.access()).code(), "even the right one is refused now");
        assertEquals("ACCOUNT_LOCKED", post("/api/staff/login", Map.of("username", staff.email(), "password", staff.password(),
                "deviceId", UUID.randomUUID().toString()), null).code(), "the login shares the counter");
        assertEquals(5, jdbc.sql("select count(*) from audit_log where action = 'STAFF_REAUTH' and outcome = 'FAILED' and actor_id = :a")
                .param("a", staff.id().toString()).query(Long.class).single());
    }

    @Test
    void reauthIsForStaffOnly() throws Exception {
        assertEquals(403, post("/api/staff/reauth", Map.of("password", PASSWORD), login(newMember()).access()).status());
        assertEquals(401, post("/api/staff/reauth", Map.of("password", PASSWORD), null).status());
        assertEquals(400, post("/api/staff/reauth", Map.of(), admin.access()).status());
    }

    // --- forced change ---

    String createStaff(String name) throws Exception {
        Res res = post("/api/staff", Map.of("username", name, "email", staffMail(), "password", STRONG, "role", "LIBRARIAN"), admin.access());
        assertEquals(201, res.status(), res.body().toString());
        return res.body().get("staffId").asString();
    }

    @Test
    void anAccountAnAdminCreatedMustChangeItsPasswordFirst() throws Exception {
        String name = "newbie-" + randomHex(4);
        String id = createStaff(name);
        Res login = post("/api/staff/login", Map.of("username", name, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null);
        assertEquals(200, login.status());
        assertTrue(login.body().get("mustChangePassword").asBoolean());
        String token = login.body().get("accessToken").asString();

        Res me = get("/api/staff/me", token);
        assertEquals(200, me.status());
        assertTrue(me.body().get("mustChangePassword").asBoolean());
        for (Res blocked : new Res[] {get("/api/members", token), get("/api/titles/" + UUID.randomUUID() + "/copies", token),
                post("/api/staff/reauth", Map.of("password", STRONG), token), post("/api/desk/returns", Map.of("tagId", "0123456789ABCDEF"), token)}) {
            assertEquals(403, blocked.status());
            assertEquals("PASSWORD_CHANGE_REQUIRED", blocked.code());
        }
        assertEquals(204, post("/api/auth/logout", Map.of("refreshToken", "unknown-token"), null).status(), "/api/auth/* stays open");

        Res wrong = post("/api/staff/me/password", Map.of("currentPassword", "not the password at all", "newPassword", NEXT), token);
        assertEquals("INVALID_CREDENTIALS", wrong.code());
        assertEquals("VALIDATION_FAILED", post("/api/staff/me/password", Map.of("currentPassword", STRONG, "newPassword", "short"), token).code());
        assertEquals("PASSWORD_TOO_WEAK", post("/api/staff/me/password", Map.of("currentPassword", STRONG, "newPassword", "qwertyuiopasdfghjkl"), token).code());
        assertEquals("VALIDATION_FAILED", post("/api/staff/me/password", Map.of("currentPassword", STRONG, "newPassword", STRONG), token).code(), "must differ");
        assertEquals("PASSWORD_CHANGE_REQUIRED", get("/api/members", token).code(), "none of that changed anything");

        assertEquals(204, post("/api/staff/me/password", Map.of("currentPassword", STRONG, "newPassword", NEXT), token).status());
        assertEquals(200, get("/api/members", token).status(), "the same session works now");
        assertFalse(get("/api/staff/me", token).body().get("mustChangePassword").asBoolean());
        assertEquals(401, post("/api/staff/login", Map.of("username", name, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
        Res again = post("/api/staff/login", Map.of("username", name, "password", NEXT, "deviceId", UUID.randomUUID().toString()), null);
        assertEquals(200, again.status());
        assertFalse(again.body().get("mustChangePassword").asBoolean());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'STAFF_PASSWORD_CHANGE' and target = :t and outcome like 'OK%'")
                .param("t", id).query(Long.class).single());
    }

    @Test
    void changingYourPasswordEndsYourOtherSessionsButNotThisOne() throws Exception {
        Account staff = newStaff(Staff.Role.LIBRARIAN);
        Session here = staffLogin(staff);
        Session elsewhere = staffLogin(staff);
        assertEquals(204, post("/api/staff/me/password", Map.of("currentPassword", staff.password(), "newPassword", NEXT), here.access()).status());
        assertEquals(200, get("/api/staff/me", here.access()).status());
        assertEquals(401, get("/api/staff/me", elsewhere.access()).status());
        assertEquals("TOKEN_INVALID", refreshAttempt(elsewhere).code());
        assertEquals(200, refreshAttempt(here).status());
    }

    @Test
    void anAdminResetNeedsNoChangeAfterwards() throws Exception {
        Account staff = newStaff(Staff.Role.LIBRARIAN);
        Session s = staffLogin(staff);
        assertEquals(204, post("/api/staff/" + staff.id() + "/password", Map.of("password", NEXT), admin.access()).status());
        assertEquals(401, get("/api/staff/me", s.access()).status());
        Session after = staffLogin(new Account(staff.id(), staff.email(), NEXT));
        assertFalse(after.pair().get("mustChangePassword").asBoolean());
        assertEquals(200, get("/api/members", after.access()).status());
    }

    @Test
    void theForcedChangeLeavesMembersAndOrdinaryStaffAlone() throws Exception {
        Session ordinary = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        assertEquals(200, get("/api/members", ordinary.access()).status());
        assertFalse(ordinary.pair().get("mustChangePassword").asBoolean());
        JsonNode me = get("/api/staff/me", ordinary.access()).body();
        assertFalse(me.get("mustChangePassword").asBoolean());
    }
}
