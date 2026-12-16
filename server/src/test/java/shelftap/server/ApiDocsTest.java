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
    void publicRoutesAreMarkedNoLoginAndTheRestKeepTheGlobalBearer() throws Exception {
        Res res = get(DOCS, staffLogin(newStaff(Staff.Role.ADMIN)).access());
        var paths = res.body().path("paths");
        for (String[] open : new String[][]{{"/api/titles", "get"}, {"/api/titles/{titleId}", "get"}, {"/api/auth/login", "post"},
                {"/api/staff/login", "post"}, {"/api/cards/{cardId}/challenge", "post"}}) {
            var security = paths.path(open[0]).path(open[1]).path("security");
            assertTrue(security.isArray() && security.isEmpty(), open[1] + " " + open[0] + " should be public: " + security);
        }
        // not public: no override, so the global bearerJwt applies
        assertTrue(paths.path("/api/fines").path("get").path("security").isMissingNode());
        assertTrue(paths.path("/api/titles").path("post").path("security").isMissingNode(), "POST /api/titles is staff-only");
        assertTrue(res.body().path("security").get(0).has("bearerJwt"));
    }

    @Test
    void theDevOnlyRoutesAreNotDocumentedInTheTestProfile() throws Exception {
        Res res = get(DOCS, staffLogin(newStaff(Staff.Role.ADMIN)).access());
        assertFalse(res.body().path("paths").propertyNames().stream().anyMatch(p -> p.startsWith("/api/dev/")));
    }
}
