package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestPropertySource(properties = {"shelftap.rate-limit.max-requests=5", "shelftap.rate-limit.gate-max-requests=3",
        "shelftap.rate-limit.public-max-requests=4"})
class RateLimitTest extends IntegrationTest {

    Res loginAttempt(String ip) throws Exception {
        // A fresh email each time, so only the IP budget (not the per-account lockout) can answer 429/423.
        return from("/api/auth/login", Map.of("email", "nobody-" + randomHex(5) + "@test.example", "password", "x",
                "deviceId", UUID.randomUUID().toString()), ip);
    }

    Res from(String path, Object body, String ip) throws Exception {
        return call(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "" : json.writeValueAsString(body))
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                }));
    }

    @Test
    void theSixthCredentialRequestFromOneIpIsRefusedWithRetryAfter() throws Exception {
        String ip = "10.1.1.1";
        for (int i = 0; i < 5; i++) {
            assertEquals(401, loginAttempt(ip).status());
        }
        Res limited = loginAttempt(ip);
        assertEquals(429, limited.status());
        assertEquals("RATE_LIMITED", limited.code());
        int retryAfter = Integer.parseInt(limited.header("Retry-After"));
        assertTrue(retryAfter >= 1 && retryAfter <= 60);
        assertEquals("application/problem+json", limited.raw().getContentType().split(";")[0]);

        assertEquals(401, loginAttempt("10.1.1.2").status(), "another IP has its own budget");
        assertEquals(200, call(MockMvcRequestBuilders.get("/api/titles").with(r -> {
            r.setRemoteAddr(ip);
            return r;
        })).status(), "the public catalog is not rate limited");
    }

    @Test
    void registrationAndRecoveryHaveTheirOwnPerAddressBuckets() throws Exception {
        String ip = "10.7.7.7";
        for (int i = 0; i < 5; i++) {
            assertEquals(202, from("/api/register/email", Map.of("email", "rl-" + randomHex(5) + "@test.example"), ip).status());
        }
        Res limited = from("/api/register/email", Map.of("email", "rl-" + randomHex(5) + "@test.example"), ip);
        assertEquals(429, limited.status());
        assertEquals("RATE_LIMITED", limited.code());
        assertTrue(Integer.parseInt(limited.header("Retry-After")) >= 1);
        assertEquals(429, from("/api/register/verify", Map.of("email", "a@test.example", "code", "123456"), ip).status(), "one bucket for the register routes");
        assertEquals(400, from("/api/recovery/code", Map.of("token", "t".repeat(43)), ip).status(), "recovery has its own bucket (RECOVERY_INVALID)");
        for (int i = 0; i < 4; i++) {
            from("/api/recovery/code", Map.of("token", "t".repeat(43)), ip);
        }
        assertEquals(429, from("/api/recovery/code", Map.of("token", "t".repeat(43)), ip).status());
        assertEquals(401, loginAttempt(ip).status(), "login is a third bucket");
        assertEquals(202, from("/api/register/email", Map.of("email", "rl-" + randomHex(5) + "@test.example"), "10.7.7.8").status(), "another address");
    }

    /** B5: each route group has its own bucket, so a NAT full of busy kiosks cannot starve the login of everybody else. */
    @Test
    void everyRouteGroupHasItsOwnBudgetPerAddress() throws Exception {
        String ip = "10.2.2.2";
        String device = UUID.randomUUID().toString();
        for (int i = 0; i < 5; i++) {
            assertEquals(401, loginAttempt(ip).status());
        }
        assertEquals(429, loginAttempt(ip).status(), "member login is used up");

        for (int i = 0; i < 5; i++) {
            assertEquals(401, from("/api/auth/refresh", Map.of("refreshToken", "x", "deviceId", device), ip).status(), "refresh " + i);
            assertEquals(401, from("/api/staff/login", Map.of("username", "x", "password", "x", "deviceId", device), ip).status(), "staff login " + i);
            assertEquals(404, from("/api/cards/0123456789ABCDEF/challenge", null, ip).status(), "card " + i);
        }
        assertEquals(429, from("/api/auth/refresh", Map.of("refreshToken", "x", "deviceId", device), ip).status());
        assertEquals(429, from("/api/staff/login", Map.of("username", "x", "password", "x", "deviceId", device), ip).status());
        assertEquals(429, from("/api/cards/0123456789ABCDEF/challenge", null, ip).status());
        assertEquals(429, from("/api/cards/0123456789ABCDEF/auth", Map.of("nonce", "AAAA", "signature", "AAAA", "deviceId", device), ip).status(),
                "challenge and auth share the card bucket");
        assertEquals(429, from("/api/auth/cccd/challenge", null, ip).status(), "the CCCD login is in the card bucket");
        assertEquals(429, from("/api/auth/cccd", Map.of(), ip).status());
        assertEquals(200, getFrom("/api/titles", ip, null).status(), "the public catalog has its own budget");
    }

    Res getFrom(String path, String ip, String gateKey) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(path).with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
        return call(gateKey == null ? request : request.header("X-Gate-Key", gateKey));
    }

    @Test
    void theGateAndThePublicCatalogAreLimitedToo() throws Exception {
        String ip = "10.4.4.4";
        String tag = "0123456789ABCDEF";
        for (int i = 0; i < 3; i++) {
            assertEquals(404, getFrom("/api/gate/" + tag, ip, GATE_KEY).status(), "no such book, but the key is good: " + i);
        }
        Res limited = getFrom("/api/gate/" + tag, ip, GATE_KEY);
        assertEquals(429, limited.status());
        assertTrue(Integer.parseInt(limited.header("Retry-After")) >= 1);
        assertEquals(404, getFrom("/api/gate/" + tag, "10.4.4.5", GATE_KEY).status(), "another address has its own gate budget");

        String other = "10.4.4.6";
        UUID titleId = newTitle(1).titleId();
        assertEquals(200, getFrom("/api/titles", other, null).status());
        assertEquals(200, getFrom("/api/titles?q=a", other, null).status());
        assertEquals(200, getFrom("/api/titles/" + titleId, other, null).status());
        assertEquals(200, getFrom("/api/catalog", other, null).status());
        assertEquals(429, getFrom("/api/titles", other, null).status(), "titles, one title and the catalog snapshot share the public budget");
        assertEquals(429, getFrom("/api/catalog", other, null).status());
        assertEquals(401, getFrom("/api/me", other, null).status(), "an authenticated route is not in that bucket");
        clock.advance(Duration.ofSeconds(61));
        assertEquals(200, getFrom("/api/catalog", other, null).status());
    }

    long badKeyRows(String ip) {
        return jdbc.sql("select count(*) from audit_log where action = 'GATE_CHECK' and outcome = 'BAD_KEY' and ip = :ip")
                .param("ip", ip).query(Long.class).single();
    }

    @Test
    void aFloodOfBadGateKeysWritesOneAuditRowPerAddressAndMinute() throws Exception {
        String ip = "10.5.5.5";
        for (int i = 0; i < 3; i++) {
            Res res = getFrom("/api/gate/0123456789ABCDEF", ip, i == 0 ? null : "wrong-key-" + i);
            assertEquals(403, res.status());
        }
        assertEquals(1, badKeyRows(ip), "three refusals, one row");
        assertEquals(1, badKeyRows(ip), "and the limited ones never reach the audit log");
        getFrom("/api/gate/0123456789ABCDEF", ip, "wrong-key-4"); // 429: over the gate budget
        assertEquals(1, badKeyRows(ip));

        clock.advance(Duration.ofSeconds(61));
        assertEquals(403, getFrom("/api/gate/0123456789ABCDEF", ip, "wrong-key-5").status());
        assertEquals(2, badKeyRows(ip), "a new minute may write one more");
        assertEquals(0, badKeyRows("10.5.5.6"));
    }

    @Test
    void theBudgetComesBackWhenTheWindowPasses() throws Exception {
        String ip = "10.3.3.3";
        for (int i = 0; i < 6; i++) {
            loginAttempt(ip);
        }
        assertEquals(429, loginAttempt(ip).status());
        clock.advance(Duration.ofSeconds(61));
        assertEquals(401, loginAttempt(ip).status());
    }
}
