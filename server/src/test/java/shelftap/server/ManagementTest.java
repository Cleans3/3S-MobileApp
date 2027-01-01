package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Catalog editing, reports, loan policy and the card list. */
class ManagementTest extends IntegrationTest {

    @Test
    void staffEditTheCatalog() throws Exception {
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        assertEquals(403, get("/api/catalog/titles", login(newMember()).access()).status());

        String isbn = "978-" + String.format("%09d", RANDOM.nextInt(999_999_999));
        Map<String, Object> book = Map.of("isbn", isbn, "title", "Sách mới " + randomHex(3), "authors", List.of("Tác giả"),
                "subjects", List.of("Thử"), "depositVnd", 70_000, "priceVnd", 200_000);
        Res created = post("/api/catalog/titles", book, staff.access());
        assertEquals(201, created.status());
        assertEquals("CONFLICT", post("/api/catalog/titles", book, staff.access()).code());
        String id = created.body().get("titleId").asString();

        String barcode = "NEW-" + randomHex(4);
        Res copy = post("/api/catalog/titles/" + id + "/copies", Map.of("barcode", barcode), staff.access());
        assertEquals(201, copy.status());
        assertTrue(copy.body().get("tagId").asString().matches("[0-9A-F]{16}"));
        assertEquals("CONFLICT", post("/api/catalog/titles/" + id + "/copies", Map.of("barcode", barcode), staff.access()).code());
        Res withdrawn = put("/api/catalog/copies/" + copy.body().get("copyId").asString(),
                Map.of("status", "WITHDRAWN", "shelf", "K1"), staff.access());
        assertEquals("WITHDRAWN", withdrawn.body().get("status").asString());
        assertEquals(1, get("/api/catalog/titles/" + id + "/copies", staff.access()).body().size());
    }

    @Test
    void onlyTheAdminChangesThePolicyAndSeesTheCards() throws Exception {
        Session admin = staffLogin(newStaff(Staff.Role.ADMIN));
        Session desk = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        assertEquals(403, get("/api/admin/policy", desk.access()).status());
        assertEquals(403, get("/api/admin/cards", desk.access()).status());

        int days = get("/api/admin/policy", admin.access()).body().get("days").asInt();
        Map<String, Object> changed = Map.of("days", 21, "maxLoans", 5, "maxRenewals", 1, "finePerDayVnd", 1000);
        assertEquals(21, put("/api/admin/policy", changed, admin.access()).body().get("days").asInt());
        assertEquals("VALIDATION_FAILED", put("/api/admin/policy",
                Map.of("days", 0, "maxLoans", 5, "maxRenewals", 1, "finePerDayVnd", 1000), admin.access()).code());
        jdbc.sql("delete from loan_policy").update();
        assertEquals(days, get("/api/admin/policy", admin.access()).body().get("days").asInt());

        assertEquals(200, get("/api/admin/cards", admin.access()).status());
        for (String report : List.of("overdue", "fines", "popular-titles", "active-members?days=7")) {
            assertEquals(200, get("/api/reports/" + report, desk.access()).status(), report);
        }
        assertEquals("VALIDATION_FAILED", get("/api/reports/popular-titles?days=0", desk.access()).code());
    }
}
