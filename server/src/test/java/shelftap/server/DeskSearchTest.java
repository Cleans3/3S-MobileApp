package shelftap.server;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shelftap.server.member.Staff.Role.LIBRARIAN;

/** server/API.md: staff search with any key, and the audit log staying quiet when a page refreshes itself. */
class DeskSearchTest extends IntegrationTest {

    private JsonNode items(Session staff, String path) throws Exception {
        Res res = get(path, staff.access());
        assertEquals(200, res.status(), () -> res.body().toString());
        return res.body().get("items");
    }

    private String value(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(String.class).single();
    }

    private JsonNode single(Session staff, String path) throws Exception {
        JsonNode items = items(staff, path);
        assertEquals(1, items.size(), () -> path + " " + items);
        return items.get(0);
    }

    @Test
    void membersAndTitlesAreFoundByABookOnlyWhileItIsOpen() throws Exception {
        Session desk = staffLogin(newStaff(LIBRARIAN));
        Account account = newMember();
        TitleFixture book = newTitle("Zebra " + randomHex(6), 1);
        UUID copy = book.copyIds().get(0);
        String barcode = value("select barcode from copy where id = :id", copy);
        Res lent = post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", copy), desk.access());
        assertEquals(201, lent.status(), () -> lent.body().toString());
        String ticket = lent.body().get("ticketId").asString();
        String code = lent.body().get("code").asString();

        for (String q : new String[]{barcode, book.tagIds().get(0), code, book.title(), value("select isbn from title where id = :id", book.titleId())}) {
            JsonNode found = single(desk, "/api/members?q=" + q);
            assertEquals("LOAN", found.get("matchedBy").asString(), q);
            assertEquals(ticket, found.get("matchedTicketId").asString(), q);
        }
        JsonNode byEmail = single(desk, "/api/members?q=" + account.email());
        assertEquals("PROFILE", byEmail.get("matchedBy").asString());
        assertTrue(byEmail.get("matchedTicketId").isNull());
        assertEquals("PROFILE", single(desk, "/api/members?q=" + account.id()).get("matchedBy").asString());

        assertEquals("TITLE", single(desk, "/api/desk/titles?q=" + book.title()).get("matchedBy").asString());
        JsonNode byBarcode = single(desk, "/api/desk/titles?q=" + barcode);
        assertEquals("COPY", byBarcode.get("matchedBy").asString());
        assertEquals(copy.toString(), byBarcode.get("matchedCopyId").asString());
        assertEquals("TICKET", single(desk, "/api/desk/titles?q=" + code).get("matchedBy").asString());
        String cccd = members.findById(account.id()).orElseThrow().cccd;
        JsonNode byMember = single(desk, "/api/desk/titles?q=" + cccd);
        assertEquals("MEMBER", byMember.get("matchedBy").asString());
        assertEquals(ticket, byMember.get("matchedTicketId").asString());

        assertEquals(200, post("/api/desk/tickets/" + ticket + "/return", null, desk.access()).status());
        assertEquals(0, items(desk, "/api/members?q=" + barcode).size(), "a closed loan says nothing about its member");
        assertEquals(0, items(desk, "/api/members?q=" + code).size());
        assertEquals(0, items(desk, "/api/desk/titles?q=" + cccd).size());
    }

    @Test
    void aHeldCopyAndTheOneCardThatCounts() throws Exception {
        Session desk = staffLogin(newStaff(LIBRARIAN));
        Account account = newMember();
        TitleFixture book = newTitle(1);
        assertEquals(201, post("/api/reservations", Map.of("titleId", book.titleId()), login(account).access()).status());
        Res copies = get("/api/titles/" + book.titleId() + "/copies", desk.access());
        assertTrue(copies.body().get(0).get("held").asBoolean());

        JsonNode none = get("/api/members/" + account.id(), desk.access()).body();
        assertTrue(none.get("card").isNull());
        Res first = post("/api/cards", Map.of("memberId", account.id()), desk.access());
        Res second = post("/api/cards", Map.of("memberId", account.id()), desk.access());
        JsonNode detail = get("/api/members/" + account.id(), desk.access()).body();
        assertEquals(second.body().get("cardId").asString(), detail.get("card").get("cardId").asString());
        assertEquals(2, detail.get("cards").size());
        assertEquals("CARD", single(desk, "/api/members?q=" + first.body().get("cardId").asString()).get("matchedBy").asString());
    }

    @Test
    void aRepeatedViewIsLoggedOnceInFiveMinutesAndAChangeAlways() throws Exception {
        Account librarian = newStaff(LIBRARIAN);
        Session desk = staffLogin(librarian);
        Account account = newMember();
        for (int i = 0; i < 3; i++) {
            get("/api/members/" + account.id(), desk.access());
        }
        assertEquals(1, rows("MEMBER_VIEW", librarian.id()));
        clock.advance(Duration.ofMinutes(6));
        get("/api/members/" + account.id(), desk.access());
        assertEquals(2, rows("MEMBER_VIEW", librarian.id()));
        put("/api/members/" + account.id() + "/status", Map.of("status", "ACTIVE"), desk.access());
        put("/api/members/" + account.id() + "/status", Map.of("status", "ACTIVE"), desk.access());
        assertEquals(2, rows("MEMBER_STATUS", librarian.id()));
    }

    private long rows(String action, UUID staff) {
        return jdbc.sql("select count(*) from audit_log where action = :a and actor_id = :s").param("a", action).param("s", staff.toString())
                .query(Long.class).single();
    }
}
