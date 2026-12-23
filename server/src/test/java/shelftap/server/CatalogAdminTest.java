package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.catalog.Catalog;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Staff catalog admin: titles, copies, the 409/404/400 cases, the role check and the catalog version. */
class CatalogAdminTest extends IntegrationTest {
    @Autowired
    Catalog catalog;

    String staff;

    @BeforeEach
    void staffSession() throws Exception {
        staff = staffLogin(newStaff(Staff.Role.LIBRARIAN)).access();
    }

    static String isbn() {
        return "978" + String.format("%010d", Math.abs(RANDOM.nextLong() % 10_000_000_000L));
    }

    static Map<String, Object> titleBody(String isbn, String title) {
        Map<String, Object> body = new HashMap<>();
        body.put("isbn", isbn);
        body.put("title", title);
        body.put("authors", List.of("First Author", "Second Author"));
        body.put("subjects", List.of());
        body.put("coverUrl", null);
        return body;
    }

    long audit(String action, String target) {
        return jdbc.sql("select count(*) from audit_log where action = :a and target = :t and outcome = 'OK'")
                .param("a", action).param("t", target).query(Long.class).single();
    }

    @Test
    void createReadBackAndTheCatalogVersionMoves() throws Exception {
        String before = catalog.version();
        String isbn = isbn();
        Res res = post("/api/titles", titleBody(isbn, "  A New Book "), staff);
        assertEquals(201, res.status());
        JsonNode t = res.body();
        assertEquals(isbn, t.get("isbn").asString());
        assertEquals("A New Book", t.get("title").asString());
        assertEquals(2, t.get("authors").size());
        assertEquals(0, t.get("subjects").size());
        assertTrue(t.get("coverUrl").isNull());
        assertEquals(0, t.get("copiesTotal").asInt());
        assertNotEquals(before, catalog.version());
        // public read sees it
        assertEquals(200, get("/api/titles/" + t.get("titleId").asString(), null).status());
        assertEquals(1, audit("TITLE_CREATE", t.get("titleId").asString()));
    }

    @Test
    void duplicateIsbnIsConflictOnCreateAndEdit() throws Exception {
        String isbn = isbn();
        assertEquals(201, post("/api/titles", titleBody(isbn, "One"), staff).status());
        Res dup = post("/api/titles", titleBody(isbn, "Two"), staff);
        assertEquals(409, dup.status());
        assertEquals("CONFLICT", dup.code());
        UUID other = newTitle(0).titleId();
        Res edit = put("/api/titles/" + other, titleBody(isbn, "Three"), staff);
        assertEquals(409, edit.status());
        assertEquals("CONFLICT", edit.code());
    }

    @Test
    void invalidTitleInputIsRejected() throws Exception {
        Map<String, Object> noAuthors = titleBody(isbn(), "X");
        noAuthors.put("authors", List.of());
        assertEquals(400, post("/api/titles", noAuthors, staff).status());
        Map<String, Object> badIsbn = titleBody("not an isbn", "X");
        assertEquals("VALIDATION_FAILED", post("/api/titles", badIsbn, staff).code());
        Map<String, Object> badCover = titleBody(isbn(), "X");
        badCover.put("coverUrl", "javascript:alert(1)");
        assertEquals(400, post("/api/titles", badCover, staff).status());
        for (String cover : new String[] {"http://img.example/c.jpg", "ftp://img.example/c.jpg", "https://", "https://a b"}) {
            Map<String, Object> notHttps = titleBody(isbn(), "X");
            notHttps.put("coverUrl", cover);
            assertEquals("VALIDATION_FAILED", post("/api/titles", notHttps, staff).code(), cover);
        }
        Map<String, Object> blankAuthor = titleBody(isbn(), "X");
        blankAuthor.put("authors", List.of(" "));
        assertEquals(400, post("/api/titles", blankAuthor, staff).status());
    }

    @Test
    void editReplacesTheRecordAndMovesTheVersion() throws Exception {
        TitleFixture fixture = newTitle(1);
        String before = catalog.version();
        Map<String, Object> body = titleBody(isbn(), "Renamed");
        body.put("subjects", List.of("Physics"));
        body.put("coverUrl", "https://img.example/c.jpg");
        Res res = put("/api/titles/" + fixture.titleId(), body, staff);
        assertEquals(200, res.status());
        assertEquals("Renamed", res.body().get("title").asString());
        assertEquals("https://img.example/c.jpg", res.body().get("coverUrl").asString());
        assertEquals("Physics", res.body().get("subjects").get(0).asString());
        assertEquals(1, res.body().get("copiesTotal").asInt());
        assertNotEquals(before, catalog.version());
        assertEquals(404, put("/api/titles/" + UUID.randomUUID(), body, staff).status());
        assertEquals(1, audit("TITLE_EDIT", fixture.titleId().toString()));
    }

    @Test
    void deleteNeedsATitleWithNoCopies() throws Exception {
        TitleFixture withCopy = newTitle(1);
        assertEquals(409, delete("/api/titles/" + withCopy.titleId(), staff).status());
        assertEquals(200, get("/api/titles/" + withCopy.titleId(), null).status());

        String id = post("/api/titles", titleBody(isbn(), "Gone"), staff).body().get("titleId").asString();
        String before = catalog.version();
        assertEquals(204, delete("/api/titles/" + id, staff).status());
        assertEquals(404, get("/api/titles/" + id, null).status());
        assertNotEquals(before, catalog.version());
        assertEquals(404, delete("/api/titles/" + id, staff).status());
        assertEquals(1, audit("TITLE_DELETE", id));
    }

    @Test
    void aTitleWithAReservationCannotBeDeleted() throws Exception {
        TitleFixture fixture = newTitle(0);
        Account member = newMember();
        jdbc.sql("insert into reservation (id, title_id, member_id, placed_at, status) values (:id, :t, :m, now(), 'WAITING')")
                .param("id", UUID.randomUUID()).param("t", fixture.titleId()).param("m", member.id()).update();
        assertEquals(409, delete("/api/titles/" + fixture.titleId(), staff).status());
    }

    @Test
    void copiesAreAddedListedAndEdited() throws Exception {
        UUID titleId = newTitle(0).titleId();
        String tag = randomHex(8);
        Map<String, Object> first = new HashMap<>();
        first.put("barcode", "B-" + randomHex(5));
        first.put("tagId", tag);
        first.put("shelf", "A1");
        Res created = post("/api/titles/" + titleId + "/copies", first, staff);
        assertEquals(201, created.status());
        assertEquals("LENDABLE", created.body().get("status").asString());
        assertFalse(created.body().get("onLoan").asBoolean());
        assertEquals(tag, created.body().get("tagId").asString());
        String copyId = created.body().get("copyId").asString();

        // two copies without a tag do not collide
        for (int i = 0; i < 2; i++) {
            Map<String, Object> untagged = new HashMap<>();
            untagged.put("barcode", "A-" + randomHex(5));
            Res r = post("/api/titles/" + titleId + "/copies", untagged, staff);
            assertEquals(201, r.status());
            assertTrue(r.body().get("tagId").isNull());
            assertTrue(r.body().get("shelf").isNull());
        }

        Res dupBarcode = post("/api/titles/" + titleId + "/copies", Map.of("barcode", first.get("barcode")), staff);
        assertEquals(409, dupBarcode.status());
        Res dupTag = post("/api/titles/" + titleId + "/copies", Map.of("barcode", "Z-" + randomHex(5), "tagId", tag), staff);
        assertEquals(409, dupTag.status());
        assertEquals(400, post("/api/titles/" + titleId + "/copies", Map.of("barcode", "Y-" + randomHex(5), "tagId", "abc"), staff).status());
        assertEquals(404, post("/api/titles/" + UUID.randomUUID() + "/copies", Map.of("barcode", "X-" + randomHex(5)), staff).status());

        Res list = get("/api/titles/" + titleId + "/copies", staff);
        assertEquals(200, list.status());
        assertEquals(3, list.body().size());
        String previous = "";
        for (JsonNode c : list.body()) {
            String barcode = c.get("barcode").asString();
            assertTrue(previous.compareTo(barcode) <= 0, "ordered by barcode");
            previous = barcode;
        }
        assertEquals(404, get("/api/titles/" + UUID.randomUUID() + "/copies", staff).status());

        Map<String, Object> edit = new HashMap<>();
        edit.put("barcode", "E-" + randomHex(5));
        edit.put("tagId", null);
        edit.put("shelf", null);
        edit.put("status", "WITHDRAWN");
        Res edited = put("/api/copies/" + copyId, edit, staff);
        assertEquals(200, edited.status());
        assertTrue(edited.body().get("tagId").isNull());
        assertTrue(edited.body().get("shelf").isNull());
        assertEquals("WITHDRAWN", edited.body().get("status").asString());
        assertEquals(404, put("/api/copies/" + UUID.randomUUID(), edit, staff).status());
        Map<String, Object> badStatus = new HashMap<>(edit);
        badStatus.put("status", "GONE");
        assertEquals(400, put("/api/copies/" + copyId, badStatus, staff).status());
        assertEquals(1, audit("COPY_EDIT", copyId));
        assertEquals(1, audit("COPY_CREATE", copyId));

        // a barcode another copy holds
        Map<String, Object> clash = new HashMap<>(edit);
        UUID otherCopy = newTitle(1).copyIds().get(0);
        clash.put("barcode", jdbc.sql("select barcode from copy where id = :id").param("id", otherCopy).query(String.class).single());
        assertEquals(409, put("/api/copies/" + copyId, clash, staff).status());
        clash.put("barcode", "F-" + randomHex(5));
        clash.put("tagId", jdbc.sql("select tag_id from copy where id = :id").param("id", otherCopy).query(String.class).single());
        assertEquals(409, put("/api/copies/" + copyId, clash, staff).status());
    }

    @Test
    void aCopyOnLoanCannotBeWithdrawn() throws Exception {
        TitleFixture fixture = newTitle(1);
        UUID copyId = fixture.copyIds().get(0);
        Account member = newMember();
        jdbc.sql("insert into loan (id, copy_id, member_id, out_at, due_at, renewals) values (:id, :c, :m, :o, :d, 0)")
                .param("id", UUID.randomUUID()).param("c", copyId).param("m", member.id())
                .param("o", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .param("d", OffsetDateTime.ofInstant(clock.instant().plusSeconds(86_400), ZoneOffset.UTC)).update();
        String barcode = jdbc.sql("select barcode from copy where id = :id").param("id", copyId).query(String.class).single();

        Res list = get("/api/titles/" + fixture.titleId() + "/copies", staff);
        assertTrue(list.body().get(0).get("onLoan").asBoolean());

        Map<String, Object> edit = new HashMap<>();
        edit.put("barcode", barcode);
        edit.put("tagId", fixture.tagIds().get(0));
        edit.put("shelf", "T2");
        edit.put("status", "LOST");
        Res refused = put("/api/copies/" + copyId, edit, staff);
        assertEquals(409, refused.status());
        assertEquals("CONFLICT", refused.code());
        edit.put("status", "LENDABLE");
        Res ok = put("/api/copies/" + copyId, edit, staff);
        assertEquals(200, ok.status());
        assertEquals("T2", ok.body().get("shelf").asString());
        assertTrue(ok.body().get("onLoan").asBoolean());
    }

    @Test
    void onlyStaffMayWrite() throws Exception {
        TitleFixture fixture = newTitle(1);
        String member = login(newMember()).access();
        Map<String, Object> body = titleBody(isbn(), "Nope");
        Map<String, Object> copy = Map.of("barcode", "N-" + randomHex(4));
        Map<String, Object> edit = Map.of("barcode", "N-" + randomHex(4), "status", "LENDABLE");
        for (String token : new String[]{null, member}) {
            int expected = token == null ? 401 : 403;
            assertEquals(expected, post("/api/titles", body, token).status());
            assertEquals(expected, put("/api/titles/" + fixture.titleId(), body, token).status());
            assertEquals(expected, delete("/api/titles/" + fixture.titleId(), token).status());
            assertEquals(expected, get("/api/titles/" + fixture.titleId() + "/copies", token).status());
            assertEquals(expected, post("/api/titles/" + fixture.titleId() + "/copies", copy, token).status());
            assertEquals(expected, put("/api/copies/" + fixture.copyIds().get(0), edit, token).status());
        }
        // the public reads stay public
        assertEquals(200, get("/api/titles/" + fixture.titleId(), null).status());
    }

    @Test
    void copyAcceptsFourteenHexNtagAndRejectsBadLengths() throws Exception {
        UUID titleId = newTitle(0).titleId();
        String ntag = "04" + randomHex(6);
        Res created = post("/api/titles/" + titleId + "/copies",
                Map.of("barcode", "N7-" + randomHex(4), "tagId", ntag), staff);
        assertEquals(201, created.status());
        assertEquals(ntag, created.body().get("tagId").asString());

        for (String bad : new String[]{"04A1B2C3D4E5F", "04A1B2C3D4E5F67", "04A1B2C3D4E5F6789", "04a1b2c3d4e5f6"}) {
            assertEquals(400, post("/api/titles/" + titleId + "/copies",
                    Map.of("barcode", "B-" + randomHex(4), "tagId", bad), staff).status(), bad);
        }
    }
}
