package shelftap.server;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static shelftap.server.member.Staff.Role.LIBRARIAN;

/** server/API.md "One member kind, two discounts". */
class MemberDiscountTest extends IntegrationTest {

    private static Map<String, Object> profile(Account member) {
        String digits = String.valueOf(100_000_000_000L + Math.abs(RANDOM.nextLong() % 899_999_999_999L));
        return new HashMap<>(Map.of("fullName", "Discount Member", "email", member.email(), "dateOfBirth", "2000-01-01",
                "cccd", digits, "phone", "0900000000"));
    }

    @Test
    void theBiggerDiscountCountsAndOldClientsKeepWorking() throws Exception {
        Session staff = staffLogin(newStaff(LIBRARIAN));
        Account member = newMember();
        Map<String, Object> body = profile(member);

        body.put("discounts", List.of("STUDENT"));
        assertFee(member, staff, body, "STUDENT", 50_000);
        body.put("discounts", List.of("STUDENT", "STAFF"));
        assertFee(member, staff, body, "STAFF", 0);
        body.put("discounts", List.of());
        body.put("memberType", "STAFF"); // discounts wins
        assertFee(member, staff, body, "PUBLIC", 100_000);
        body.remove("discounts"); // the desktop app
        assertFee(member, staff, body, "STAFF", 0);
        body.put("memberType", "STUDENT");
        assertFee(member, staff, body, "STUDENT", 50_000);

        body.remove("memberType");
        Map<String, Object> added = profile(member);
        added.remove("memberType");
        added.put("cccd", String.format("%012d", java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000_000L)));
        added.put("initialPassword", "correct horse battery 9");
        added.put("email", "new-" + member.email());
        added.put("discounts", List.of("STUDENT"));
        Res created = post("/api/members", added, staff.access());
        assertEquals(201, created.status(), () -> created.body().toString());
        assertEquals("VALIDATION_FAILED", put("/api/members/" + member.id(), body, staff.access()).code());
        body.put("discounts", java.util.Arrays.asList((Object) null));
        assertEquals("VALIDATION_FAILED", put("/api/members/" + member.id(), body, staff.access()).code());

        JsonNode policy = get("/api/policy", staff.access()).body();
        assertEquals(100_000, policy.get("annualFeeBaseVnd").asLong());
        assertEquals(50, policy.get("discountPercent").get("STUDENT").asInt());
        assertEquals(100, policy.get("discountPercent").get("STAFF").asInt());
    }

    private void assertFee(Account member, Session staff, Map<String, Object> body, String memberType, long fee) throws Exception {
        Res saved = put("/api/members/" + member.id(), body, staff.access());
        assertEquals(200, saved.status(), () -> saved.body().toString());
        assertEquals(memberType, saved.body().get("memberType").asString());
        JsonNode me = get("/api/me", login(member).access()).body();
        assertEquals(fee, me.get("annualFeeVnd").asLong());
        assertEquals(memberType, me.get("memberType").asString());
        assertEquals(saved.body().get("discounts"), me.get("discounts"));
    }
}
