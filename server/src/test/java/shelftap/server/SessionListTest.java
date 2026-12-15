package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.member.Staff;
import shelftap.server.security.JwtService;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The member's session list: who is signed in where, and ending a session (API.md, Member section). */
class SessionListTest extends IntegrationTest {
    @Autowired
    JwtService jwt;

    Session loginAs(Account account, String deviceName) throws Exception {
        UUID device = UUID.randomUUID();
        Map<String, Object> body = new HashMap<>(Map.of("email", account.email(), "password", account.password(), "deviceId", device.toString()));
        if (deviceName != null) {
            body.put("deviceName", deviceName);
        }
        Res res = post("/api/auth/login", body, null);
        assertEquals(200, res.status(), String.valueOf(res.body()));
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(), device, res.body());
    }

    JsonNode sessions(Session who) throws Exception {
        Res res = get("/api/me/sessions", who.access());
        assertEquals(200, res.status());
        return res.body();
    }

    String sid(Session who) {
        return claims(who.access()).get("sid").asString();
    }

    @Test
    void theListShowsMyLoginsNewestFirstWithNamesAndMarksTheCurrentOne() throws Exception {
        Account me = newMember();
        Session first = loginAs(me, "Pixel 7");
        clock.advance(Duration.ofSeconds(5));
        Session second = loginAs(me, "Galaxy A14");
        clock.advance(Duration.ofSeconds(5));
        Session third = loginAs(me, null);
        loginAs(newMember(), "Someone else's phone");

        JsonNode list = sessions(first);
        assertEquals(3, list.size(), "only my own sessions");
        assertEquals(sid(third), list.get(0).get("sessionId").asString());
        assertTrue(list.get(0).get("deviceName").isNull());
        assertEquals(sid(second), list.get(1).get("sessionId").asString());
        assertEquals("Galaxy A14", list.get(1).get("deviceName").asString());
        assertEquals(sid(first), list.get(2).get("sessionId").asString());
        assertEquals("Pixel 7", list.get(2).get("deviceName").asString());
        assertEquals("PWD", list.get(2).get("method").asString());
        for (JsonNode item : list) {
            assertEquals(item.get("sessionId").asString().equals(sid(first)), item.get("current").asBoolean());
        }
    }

    @Test
    void aRefreshKeepsTheSameSessionAndItsNameAndMovesLastUsed() throws Exception {
        Account me = newMember();
        Session phone = loginAs(me, "Pixel 7");
        Instant created = Instant.parse(sessions(phone).get(0).get("createdAt").asString());
        clock.advance(Duration.ofDays(2));
        Res refreshed = post("/api/auth/refresh", Map.of("refreshToken", phone.refresh(), "deviceId", phone.device().toString()), null);
        assertEquals(200, refreshed.status());

        JsonNode list = get("/api/me/sessions", refreshed.body().get("accessToken").asString()).body();
        assertEquals(1, list.size(), "a rotation is not a new session");
        assertEquals(sid(phone), list.get(0).get("sessionId").asString());
        assertEquals("Pixel 7", list.get(0).get("deviceName").asString(), "the name survives the rotation");
        assertEquals(created, Instant.parse(list.get(0).get("createdAt").asString()), "createdAt is the login");
        assertEquals(created.plus(Duration.ofDays(2)), Instant.parse(list.get(0).get("lastUsedAt").asString()));
    }

    @Test
    void deviceNamesAreCleanedAndBounded() throws Exception {
        Account me = newMember();
        Session messy = loginAs(me, "  My\n Phone‮  \u0007 X ");
        assertEquals("My Phone X", sessions(messy).get(0).get("deviceName").asString());

        clock.advance(Duration.ofSeconds(1)); // the list is newest first, and whole seconds tie
        Session blank = loginAs(me, "  \n ");
        assertTrue(sessions(blank).get(0).get("deviceName").isNull());

        Res tooLong = post("/api/auth/login", Map.of("email", me.email(), "password", me.password(),
                "deviceId", UUID.randomUUID().toString(), "deviceName", "x".repeat(61)), null);
        assertEquals(400, tooLong.status());
        assertEquals("VALIDATION_FAILED", tooLong.code());
    }

    @Test
    void endingAnotherSessionRefusesItsTokensAtOnce() throws Exception {
        Account me = newMember();
        Session laptopAtHome = loginAs(me, "Pixel 7");
        Session lostPhone = loginAs(me, "Old phone");
        assertEquals(200, get("/api/me", lostPhone.access()).status());

        assertEquals(204, delete("/api/me/sessions/" + sid(lostPhone), laptopAtHome.access()).status());

        Res stale = get("/api/me", lostPhone.access());
        assertEquals(401, stale.status(), "the access token of the ended session does not live on for 15 minutes");
        assertEquals("TOKEN_INVALID", stale.code());
        assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", lostPhone.refresh(), "deviceId", lostPhone.device().toString()), null).code());
        assertEquals(200, get("/api/me", laptopAtHome.access()).status(), "the current session is untouched");
        JsonNode list = sessions(laptopAtHome);
        assertEquals(1, list.size());
        assertEquals(sid(laptopAtHome), list.get(0).get("sessionId").asString());
    }

    @Test
    void endingSomeoneElsesSessionLooksLikeEndingAnUnknownOne() throws Exception {
        Session mine = loginAs(newMember(), "Mine");
        Session theirs = loginAs(newMember(), "Theirs");

        Res other = delete("/api/me/sessions/" + sid(theirs), mine.access());
        Res unknown = delete("/api/me/sessions/" + UUID.randomUUID(), mine.access());
        assertEquals(404, other.status());
        assertEquals("NOT_FOUND", other.code());
        assertEquals(unknown.status(), other.status());
        assertEquals(unknown.body().get("detail").asString(), other.body().get("detail").asString());
        assertEquals(200, get("/api/me", theirs.access()).status(), "their session is still alive");
        assertEquals(2, jdbc.sql("select count(*) from audit_log where action = 'SESSION_REVOKE' and outcome = 'DENIED_NOT_FOUND' and actor_id = :m")
                .param("m", claims(mine.access()).get("sub").asString()).query(Long.class).single());
    }

    @Test
    void signingOutEverywhereElseKeepsOnlyTheCurrentSession() throws Exception {
        Account me = newMember();
        Session current = loginAs(me, "This one");
        Session b = loginAs(me, "B");
        Session c = loginAs(me, "C");

        assertEquals(204, delete("/api/me/sessions", current.access()).status());

        assertEquals(401, get("/api/me", b.access()).status());
        assertEquals(401, get("/api/me", c.access()).status());
        assertEquals(200, get("/api/me", current.access()).status());
        assertEquals(1, sessions(current).size());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'SESSION_REVOKE_OTHERS' and outcome = 'OK_2' and actor_id = :m")
                .param("m", claims(current.access()).get("sub").asString()).query(Long.class).single());
    }

    @Test
    void endingTheCurrentSessionSignsThisDeviceOutAtOnce() throws Exception {
        Session me = loginAs(newMember(), "Pixel 7");
        assertEquals(204, delete("/api/me/sessions/" + sid(me), me.access()).status());
        assertEquals(401, get("/api/me", me.access()).status());
    }

    @Test
    void aLogoutEndsTheAccessTokenAtOnceToo() throws Exception {
        Session me = loginAs(newMember(), "Pixel 7");
        assertEquals(204, post("/api/auth/logout", Map.of("refreshToken", me.refresh()), null).status());
        assertEquals(401, get("/api/me", me.access()).status(), "before the session check this worked for up to 15 minutes");
    }

    @Test
    void aCardSessionMayLookButNotEnd() throws Exception {
        Account account = newMember();
        Session password = loginAs(account, "Pixel 7");
        Session other = loginAs(account, "Other");
        // A card login proves possession only: the same session id and member, but amr = card.
        String cardToken = jwt.issue(account.id(), "MEMBER", java.util.List.of("card"), UUID.fromString(sid(password)), password.device(), clock.instant());

        assertEquals(200, get("/api/me/sessions", cardToken).status());
        Res one = delete("/api/me/sessions/" + sid(other), cardToken);
        assertEquals(403, one.status());
        assertEquals("STEP_UP_REQUIRED", one.code());
        assertEquals("STEP_UP_REQUIRED", delete("/api/me/sessions", cardToken).code());
        assertEquals(200, get("/api/me", other.access()).status(), "nothing was ended");
    }

    @Test
    void staffTokensDoNotReachTheMemberSessionEndpoints() throws Exception {
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        assertEquals(403, get("/api/me/sessions", staff.access()).status());
        assertEquals(403, delete("/api/me/sessions", staff.access()).status());
    }

    @Test
    void aSessionWhoseRefreshTokenHasExpiredIsNotListed() throws Exception {
        Account me = newMember();
        Session old = loginAs(me, "Old");
        assertEquals(1, sessions(old).size());
        clock.advance(Duration.ofDays(31)); // past the 30 days of the refresh token

        Session fresh = loginAs(me, "Fresh");
        JsonNode list = sessions(fresh);
        assertEquals(1, list.size());
        assertEquals("Fresh", list.get(0).get("deviceName").asString());
        assertNotEquals(sid(old), list.get(0).get("sessionId").asString());
    }

    // --- the session limit (shelftap.auth.max-sessions, 5) ---

    @Test
    void aSixthLoginEndsTheLeastRecentlyUsedSession() throws Exception {
        Account me = newMember();
        Session[] phones = new Session[6];
        for (int i = 0; i < 5; i++) {
            phones[i] = loginAs(me, "Phone " + i);
            clock.advance(Duration.ofSeconds(5));
        }
        // Phone 0 is the oldest login, but it is used again, so Phone 1 is now the least recently used.
        Res used = post("/api/auth/refresh", Map.of("refreshToken", phones[0].refresh(), "deviceId", phones[0].device().toString()), null);
        assertEquals(200, used.status());
        String phone0Access = used.body().get("accessToken").asString();
        clock.advance(Duration.ofSeconds(5));

        phones[5] = loginAs(me, "Phone 5");

        assertEquals(401, get("/api/me", phones[1].access()).status(), "the least recently used session was ended");
        assertEquals(200, get("/api/me", phone0Access).status(), "a session that was used lately stays");
        for (int i = 2; i <= 5; i++) {
            assertEquals(200, get("/api/me", phones[i].access()).status(), "phone " + i);
        }
        assertEquals(5, sessions(phones[5]).size());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'SESSION_REVOKE' and outcome = 'EVICTED_LIMIT' and target = :t")
                .param("t", sid(phones[1])).query(Long.class).single());
    }

    @Test
    void expiredSessionsDoNotCountTowardsTheLimit() throws Exception {
        Account me = newMember();
        for (int i = 0; i < 5; i++) {
            loginAs(me, "Old " + i);
        }
        clock.advance(Duration.ofDays(31)); // all five refresh tokens are past their 30 days
        Session fresh = loginAs(me, "Fresh");
        Session second = loginAs(me, "Second");
        assertEquals(200, get("/api/me", fresh.access()).status(), "nothing live was evicted");
        assertEquals(2, sessions(second).size());
    }

    @Test
    void theLimitIsPerMember() throws Exception {
        Session other = loginAs(newMember(), "Someone else");
        Account me = newMember();
        for (int i = 0; i < 7; i++) {
            loginAs(me, "Phone " + i);
        }
        assertEquals(200, get("/api/me", other.access()).status());
    }

    // --- staff ---

    @Test
    void staffSeesAndEndsEveryActiveSessionOfAMember() throws Exception {
        Account member = newMember();
        Session a = loginAs(member, "Pixel 7");
        Session b = loginAs(member, "Lost phone");
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));

        Res list = get("/api/members/" + member.id() + "/sessions", staff.access());
        assertEquals(200, list.status());
        assertEquals(2, list.body().size());
        for (JsonNode item : list.body()) {
            assertFalse(item.get("current").asBoolean());
        }

        assertEquals(204, delete("/api/members/" + member.id() + "/sessions", staff.access()).status());

        assertEquals(401, get("/api/me", a.access()).status());
        assertEquals(401, get("/api/me", b.access()).status());
        assertEquals(0, get("/api/members/" + member.id() + "/sessions", staff.access()).body().size());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'SESSION_REVOKE_STAFF' and outcome = 'OK_2' and target = :t and actor_type = 'STAFF'")
                .param("t", member.id().toString()).query(Long.class).single(), "the audit row names the staff account");
        assertEquals(200, get("/api/me", loginAs(member, "New phone").access()).status(), "the member can sign in again");
    }

    @Test
    void anUnknownMemberIsNotFoundForStaff() throws Exception {
        Session staff = staffLogin(newStaff(Staff.Role.ADMIN));
        assertEquals("NOT_FOUND", get("/api/members/" + UUID.randomUUID() + "/sessions", staff.access()).code());
        assertEquals("NOT_FOUND", delete("/api/members/" + UUID.randomUUID() + "/sessions", staff.access()).code());
    }

    @Test
    void aMemberTokenCannotUseTheStaffSessionEndpoints() throws Exception {
        Account member = newMember();
        Session me = loginAs(member, "Pixel 7");
        Session other = loginAs(newMember(), "Someone else");
        assertEquals(403, get("/api/members/" + member.id() + "/sessions", me.access()).status());
        assertEquals(403, delete("/api/members/" + claims(other.access()).get("sub").asString() + "/sessions", me.access()).status());
        assertEquals(200, get("/api/me", other.access()).status());
    }
}
