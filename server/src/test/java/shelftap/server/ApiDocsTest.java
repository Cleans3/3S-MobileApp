package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GET /api/docs/openapi.json: the generated spec the staff web API page reads is for ADMIN only. */
class ApiDocsTest extends IntegrationTest {
    static final String DOCS = "/api/docs/openapi.json";

    @Test
    void anonymousGets401AndLibrarianAndMemberGet403() throws Exception {
        assertEquals(401, get(DOCS, null).status());
        assertEquals(403, get(DOCS, staffLogin(newStaff(Staff.Role.LIBRARIAN)).access()).status());
        assertEquals(403, get(DOCS, login(newMember()).access()).status());
    }

    @Test
    void adminGetsTheSpecWithBearerSchemeAndARelativeServer() throws Exception {
        Res res = get(DOCS, staffLogin(newStaff(Staff.Role.ADMIN)).access());
        assertEquals(200, res.status());
        assertTrue(res.body().path("paths").has("/api/titles"), "paths");
        assertTrue(res.body().path("paths").has("/api/staff/login"), "paths");
        assertEquals("ShelfTap API", res.body().path("info").path("title").asString());
        assertEquals("/", res.body().path("servers").get(0).path("url").asString());
        assertEquals("bearer", res.body().path("components").path("securitySchemes").path("bearerJwt").path("scheme").asString());
        assertFalse(res.body().path("security").isMissingNode(), "bearer applied globally");
    }

    @Test
    void theDevOnlyRoutesAreNotDocumentedInTheTestProfile() throws Exception {
        Res res = get(DOCS, staffLogin(newStaff(Staff.Role.ADMIN)).access());
        assertFalse(res.body().path("paths").propertyNames().stream().anyMatch(p -> p.startsWith("/api/dev/")));
    }
}
