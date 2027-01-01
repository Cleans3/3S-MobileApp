package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StaffAdminTest extends IntegrationTest {

    @Test
    void onlyAnAdminManagesLibrariansAndALockedOneCannotLogIn() throws Exception {
        Session admin = staffLogin(newStaff(Staff.Role.ADMIN));
        Account desk = newStaff(Staff.Role.LIBRARIAN);
        Session librarian = staffLogin(desk);
        assertEquals(403, get("/api/admin/staff", librarian.access()).status());
        assertEquals(403, post("/api/admin/staff", Map.of("username", "intruder", "password", PASSWORD), librarian.access()).status());

        String name = "desk-" + randomHex(4).toLowerCase();
        Res created = post("/api/admin/staff", Map.of("username", name, "password", PASSWORD), admin.access());
        assertEquals(201, created.status());
        assertEquals("LIBRARIAN", created.body().get("role").asString());
        assertEquals("CONFLICT", post("/api/admin/staff", Map.of("username", name.toUpperCase(), "password", PASSWORD), admin.access()).code());
        assertEquals("VALIDATION_FAILED", post("/api/admin/staff", Map.of("username", "short-pw", "password", "123"), admin.access()).code());

        String id = created.body().get("staffId").asString();
        assertFalse(put("/api/admin/staff/" + id, Map.of("active", false), admin.access()).body().get("active").asBoolean());
        assertEquals(401, post("/api/staff/login", Map.of("username", name, "password", PASSWORD,
                "deviceId", UUID.randomUUID().toString()), null).status());

        assertEquals(200, put("/api/admin/staff/" + desk.id(), Map.of("password", "another long password"), admin.access()).status());
        assertEquals(401, post("/api/auth/refresh", Map.of("refreshToken", librarian.refresh(), "deviceId", librarian.device().toString()), null).status(),
                "a new password ends the old session");

        String adminId = claims(admin.access()).get("sub").asString();
        assertEquals(403, put("/api/admin/staff/" + adminId, Map.of("active", false), admin.access()).status());
    }
}
