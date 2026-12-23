package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import shelftap.server.loan.Retention;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The admin request log (API.md "Request log"): what is recorded, what never is, who may read it, and how long it stays. */
class RequestLogTest extends IntegrationTest {
    @Autowired
    Retention retention;

    Session admin() throws Exception {
        return staffLogin(newStaff(Staff.Role.ADMIN));
    }

    JsonNode rows(Session admin, String query) throws Exception {
        Res res = get("/api/admin/request-log?" + query, admin.access());
        assertEquals(200, res.status(), res.body().toString());
        return res.body().get("items");
    }

    @Test
    void anAnonymousRequestKeepsTheRouteTemplateAndTheClaimedDeviceOnly() throws Exception {
        TitleFixture book = newTitle(1);
        UUID device = UUID.randomUUID();
        call(MockMvcRequestBuilders.get("/api/titles/" + book.titleId()).header("X-Device-Id", device.toString()));
        call(MockMvcRequestBuilders.get("/api/titles?q=private-search").header("X-Device-Id", device.toString()));
        call(MockMvcRequestBuilders.get("/api/me/loans").header("X-Device-Id", device.toString()));
        call(MockMvcRequestBuilders.get("/api/no/such/" + book.titleId()).header("X-Device-Id", device.toString()));

        JsonNode log = rows(admin(), "deviceId=" + device);
        assertEquals(4, log.size());
        assertEquals("(unmatched)", log.get(0).get("route").asString());
        assertEquals("/api/me/loans", log.get(1).get("route").asString(), "a refusal before dispatch still names the route");
        assertEquals(401, log.get(1).get("status").asInt());
        assertEquals("TOKEN_INVALID", log.get(1).get("errorCode").asString());
        assertEquals("/api/titles", log.get(2).get("route").asString());
        assertEquals("/api/titles/{titleId}", log.get(3).get("route").asString());
        assertTrue(log.get(3).get("actorType").isNull());
        assertTrue(log.get(3).get("errorCode").isNull());
        assertFalse(log.toString().contains(book.titleId().toString()), "no title id anywhere");
        assertFalse(log.toString().contains("private-search"), "no query string");
    }

    @Test
    void aSignedInRequestNamesTheAccountAndTheSessionsDevice() throws Exception {
        Account account = newMember();
        UUID device = UUID.randomUUID();
        Res login = post("/api/auth/login", Map.of("email", account.email(), "password", account.password(),
                "deviceId", device.toString(), "deviceName", "Pixel 4a"), null);
        String access = login.body().get("accessToken").asString();
        // the header loses against the session's own device
        call(withToken(MockMvcRequestBuilders.get("/api/me"), access).header("X-Device-Id", UUID.randomUUID().toString()));
        post("/api/reservations", Map.of("titleId", UUID.randomUUID().toString()), access);

        Session admin = admin();
        JsonNode log = rows(admin, "memberId=" + account.id());
        assertEquals(3, log.size(), "login, me, reservation");
        for (JsonNode row : log) {
            assertEquals("MEMBER", row.get("actorType").asString());
            assertEquals(account.id().toString(), row.get("actorId").asString());
            assertEquals("Test Member", row.get("actorName").asString());
            assertEquals(device.toString(), row.get("deviceId").asString());
            assertEquals("Pixel 4a", row.get("deviceName").asString());
        }
        assertEquals("/api/auth/login", log.get(2).get("route").asString());

        assertEquals(1, rows(admin, "memberId=" + account.id() + "&errorCode=NOT_FOUND").size());
        assertEquals(1, rows(admin, "memberId=" + account.id() + "&status=404").size());
        assertEquals(1, rows(admin, "memberId=" + account.id() + "&route=RESERV").size());
        assertEquals(0, rows(admin, "memberId=" + account.id() + "&to=2000-01-01T00:00:00Z").size());
        assertEquals(3, rows(admin, "memberId=" + account.id() + "&from=2000-01-01T00:00:00Z").size());

        Res first = get("/api/admin/request-log?memberId=" + account.id() + "&limit=2", admin.access());
        assertEquals(2, first.body().get("items").size());
        long next = first.body().get("nextBefore").asLong();
        Res second = get("/api/admin/request-log?memberId=" + account.id() + "&limit=2&before=" + next, admin.access());
        assertEquals(1, second.body().get("items").size());
        assertTrue(second.body().get("nextBefore").isNull());
    }

    @Test
    void onlyAnAdminReadsItAndReadingIsAudited() throws Exception {
        assertEquals(401, get("/api/admin/request-log", null).status());
        assertEquals(403, get("/api/admin/request-log", login(newMember()).access()).status());
        assertEquals(403, get("/api/admin/request-log", staffLogin(newStaff(Staff.Role.LIBRARIAN)).access()).status());

        Account account = newStaff(Staff.Role.ADMIN);
        Session admin = staffLogin(account);
        assertEquals(400, get("/api/admin/request-log?limit=201", admin.access()).status());
        assertEquals(400, get("/api/admin/request-log?from=yesterday", admin.access()).status());
        JsonNode mine = rows(admin, "staffId=" + account.id());
        assertEquals(1, mine.size(), "the login; reading the log is not logged here");
        assertEquals(account.email(), mine.get(0).get("actorName").asString());
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'REQUEST_LOG_VIEW' and actor_id = :a")
                .param("a", account.id().toString()).query(Long.class).single());
    }

    @Test
    void readingIsNotTiedToAMemberWhoKeepsNoHistory() throws Exception {
        Account account = newMember();
        Session member = login(account);
        Session admin = admin();
        TitleFixture book = newTitle(2);
        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access()).status());
        String mine = "memberId=" + account.id() + "&route=/api/loans";
        assertEquals(1, rows(admin, mine).size(), "history on: the borrow names the member");

        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), member.access()).status());
        assertEquals(0, rows(admin, mine).size(), "history off scrubs the rows already written");

        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(1)), member.access()).status());
        assertEquals(0, rows(admin, mine).size(), "and new ones are written without the member");
        JsonNode borrow = rows(admin, "route=/api/loans&limit=1").get(0);
        assertTrue(borrow.get("actorId").isNull());
        assertTrue(borrow.get("deviceId").isNull());
        assertTrue(borrow.get("ip").isNull());
        assertFalse(rows(admin, "memberId=" + account.id()).isEmpty(), "other actions still name the member");
    }

    @Test
    void rowsAreDeletedAfterThirtyDays() throws Exception {
        UUID device = UUID.randomUUID();
        call(MockMvcRequestBuilders.get("/api/titles").header("X-Device-Id", device.toString()));
        assertEquals(1, rows(admin(), "deviceId=" + device).size());

        clock.advance(Duration.ofDays(29));
        retention.run();
        assertEquals(1, rows(admin(), "deviceId=" + device).size());

        clock.advance(Duration.ofDays(2));
        retention.run();
        assertEquals(0, rows(admin(), "deviceId=" + device).size());
    }
}
