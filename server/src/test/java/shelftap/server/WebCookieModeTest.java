package shelftap.server;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B1: the staff web UI keeps its refresh token in an HttpOnly cookie, behind a header and an exact Origin (API.md "Web client"). */
class WebCookieModeTest extends IntegrationTest {
    static final String ORIGIN = "https://library.test.example"; // application-test.yml

    Res web(String path, Object body, String origin, String cookie) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)).header("X-ShelfTap-Client", "web");
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (cookie != null) {
            request.cookie(new Cookie("st_rt", cookie));
        }
        return call(request);
    }

    Res webLogin(Account staff, UUID device) throws Exception {
        return web("/api/staff/login", Map.of("username", staff.email(), "password", staff.password(), "deviceId", device.toString()), ORIGIN, null);
    }

    static String setCookie(Res res) {
        return res.header("Set-Cookie");
    }

    static String tokenOf(Res res) {
        String header = setCookie(res);
        assertTrue(header != null && header.startsWith("st_rt="), "Set-Cookie: " + header);
        return header.substring("st_rt=".length(), header.indexOf(';'));
    }

    @Test
    void staffLoginInTheBrowserPutsTheRefreshTokenInAnHttpOnlyCookieAndNotInTheBody() throws Exception {
        Res res = webLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN), UUID.randomUUID());
        assertEquals(200, res.status());
        assertTrue(res.body().get("refreshToken").isNull(), "no refresh token in the body");
        assertFalse(res.body().get("accessToken").asString().isBlank());
        String cookie = setCookie(res);
        for (String attribute : new String[] {"HttpOnly", "Secure", "SameSite=Strict", "Path=/api/auth", "Max-Age=86400"}) { // gitleaks:allow (cookie attribute names, not a key)
            assertTrue(cookie.contains(attribute), attribute + " in " + cookie);
        }
        assertTrue(tokenOf(res).length() >= 40);
        assertFalse(res.raw().getContentAsString().contains(tokenOf(res)), "the token is nowhere in the body");
    }

    @Test
    void withoutTheHeaderNothingChanges() throws Exception {
        Account staff = newStaff(shelftap.server.member.Staff.Role.LIBRARIAN);
        Session s = staffLogin(staff);
        assertFalse(s.refresh().isBlank());
        Res plain = post("/api/staff/login", Map.of("username", staff.email(), "password", staff.password(), "deviceId", UUID.randomUUID().toString()), null);
        assertNull(setCookie(plain));
        // and a member login ignores the header
        Account member = newMember();
        Res memberLogin = web("/api/auth/login", Map.of("email", member.email(), "password", member.password(), "deviceId", UUID.randomUUID().toString()), ORIGIN, null);
        assertEquals(200, memberLogin.status());
        assertFalse(memberLogin.body().get("refreshToken").isNull());
        assertNull(setCookie(memberLogin));
    }

    @Test
    void aMissingOrForeignOriginIsForbiddenOnAllThreeRoutes() throws Exception {
        Account staff = newStaff(shelftap.server.member.Staff.Role.LIBRARIAN);
        UUID device = UUID.randomUUID();
        Map<String, Object> login = Map.of("username", staff.email(), "password", staff.password(), "deviceId", device.toString());
        for (String origin : new String[] {null, "https://evil.example", "https://library.test.example.evil.example", "http://library.test.example", ORIGIN + "/"}) {
            Res res = web("/api/staff/login", login, origin, null);
            assertEquals(403, res.status(), String.valueOf(origin));
            assertEquals("FORBIDDEN", res.code());
            assertNull(setCookie(res));
        }
        String token = tokenOf(webLogin(staff, device));
        assertEquals("FORBIDDEN", web("/api/auth/refresh", Map.of("deviceId", device.toString()), "https://evil.example", token).code());
        assertEquals("FORBIDDEN", web("/api/auth/refresh", Map.of("deviceId", device.toString()), null, token).code());
        assertEquals("FORBIDDEN", web("/api/auth/logout", Map.of(), "https://evil.example", token).code());
        // nothing happened to the session: the token still refreshes from the real origin
        assertEquals(200, web("/api/auth/refresh", Map.of("deviceId", device.toString()), ORIGIN, token).status());
    }

    @Test
    void refreshReadsTheCookieRotatesItAndDetectsReuse() throws Exception {
        Account staff = newStaff(shelftap.server.member.Staff.Role.LIBRARIAN);
        UUID device = UUID.randomUUID();
        String first = tokenOf(webLogin(staff, device));

        Res rotated = web("/api/auth/refresh", Map.of("deviceId", device.toString()), ORIGIN, first);
        assertEquals(200, rotated.status());
        assertTrue(rotated.body().get("refreshToken").isNull());
        String second = tokenOf(rotated);
        assertNotEquals(first, second);
        assertEquals(200, get("/api/staff/me", rotated.body().get("accessToken").asString()).status());

        Res reuse = web("/api/auth/refresh", Map.of("deviceId", device.toString()), ORIGIN, first);
        assertEquals(401, reuse.status());
        assertEquals("TOKEN_REUSED", reuse.code());
        assertEquals("TOKEN_INVALID", web("/api/auth/refresh", Map.of("deviceId", device.toString()), ORIGIN, second).code(), "the whole family is revoked");
    }

    @Test
    void noCookieIsInvalidAndABodyTokenIsIgnored() throws Exception {
        Account staff = newStaff(shelftap.server.member.Staff.Role.LIBRARIAN);
        Session s = staffLogin(staff); // a body-mode login: it has a refresh token in the body
        Res res = web("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), ORIGIN, null);
        assertEquals(401, res.status());
        assertEquals("TOKEN_INVALID", res.code());
        assertEquals(200, post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null).status(),
                "the token was not touched, and body mode still works for desktop and Android");
    }

    @Test
    void aMembersTokenInTheCookieIsInvalidAndNotConsumed() throws Exception {
        Account member = newMember();
        Session m = login(member);
        Res res = web("/api/auth/refresh", Map.of("deviceId", m.device().toString()), ORIGIN, m.refresh());
        assertEquals("TOKEN_INVALID", res.code());
        assertNull(setCookie(res));
        assertEquals(200, post("/api/auth/refresh", Map.of("refreshToken", m.refresh(), "deviceId", m.device().toString()), null).status());
    }

    @Test
    void logoutRevokesTheSessionAndClearsTheCookie() throws Exception {
        Account staff = newStaff(shelftap.server.member.Staff.Role.LIBRARIAN);
        UUID device = UUID.randomUUID();
        Res login = webLogin(staff, device);
        String token = tokenOf(login);
        String access = login.body().get("accessToken").asString();

        Res out = web("/api/auth/logout", Map.of(), ORIGIN, token);
        assertEquals(204, out.status());
        String cleared = setCookie(out);
        assertTrue(cleared.startsWith("st_rt=;") && cleared.contains("Max-Age=0") && cleared.contains("HttpOnly") && cleared.contains("Path=/api/auth"), cleared);
        assertEquals("TOKEN_INVALID", web("/api/auth/refresh", Map.of("deviceId", device.toString()), ORIGIN, token).code());
        assertEquals(401, get("/api/staff/me", access).status(), "the access token of that session ends at once too");

        Res again = web("/api/auth/logout", Map.of(), ORIGIN, null);
        assertEquals(204, again.status(), "no cookie: still 204, cookie cleared");
        assertTrue(setCookie(again).contains("Max-Age=0"));
    }
}
