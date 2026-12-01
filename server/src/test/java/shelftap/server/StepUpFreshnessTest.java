package shelftap.server;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** History, privacy and ending sessions need a password login no older than 15 minutes (API.md). */
class StepUpFreshnessTest extends IntegrationTest {
    Session refreshed(Session s) throws Exception {
        Res res = post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null);
        assertEquals(200, res.status());
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(), s.device(), res.body());
    }

    @Test
    void theTokenCarriesTheLoginTimeAndARefreshKeepsIt() throws Exception {
        Session s = login(newMember());
        long at = claims(s.access()).get("auth_time").asLong();
        clock.advance(Duration.ofMinutes(10));
        Session later = refreshed(s);
        assertEquals(at, claims(later.access()).get("auth_time").asLong(), "refreshing is not proving who you are");
        assertTrue(claims(later.access()).get("iat").asLong() > at);
    }

    @Test
    void aFreshPasswordLoginMayReadHistoryAndAnOldOneMustTypeThePasswordAgain() throws Exception {
        Account account = newMember();
        Session s = login(account);
        assertEquals(200, get("/api/me/history", s.access()).status());

        clock.advance(Duration.ofMinutes(10));
        Session at10 = refreshed(s);
        assertEquals(200, get("/api/me/history", at10.access()).status(), "10 minutes after the login");

        clock.advance(Duration.ofMinutes(10));
        Session at20 = refreshed(at10);
        Res stale = get("/api/me/history", at20.access());
        assertEquals(403, stale.status(), "20 minutes after the login, though the token itself is new");
        assertEquals("STEP_UP_REQUIRED", stale.code());
        assertEquals(200, get("/api/me/loans", at20.access()).status(), "ordinary reads need no fresh login");

        Session again = login(account); // what the app's password dialog does
        assertEquals(200, get("/api/me/history", again.access()).status());
    }

    @Test
    void privacyAndEndingSessionsNeedAFreshLoginToo() throws Exception {
        Account account = newMember();
        Session old = login(account);
        Session other = login(account);
        clock.advance(Duration.ofMinutes(20));
        Session stale = refreshed(old);

        assertEquals("STEP_UP_REQUIRED", put("/api/me/privacy", Map.of("historyEnabled", false), stale.access()).code());
        assertEquals("STEP_UP_REQUIRED", delete("/api/me/sessions", stale.access()).code());
        assertEquals("STEP_UP_REQUIRED", delete("/api/me/sessions/" + claims(other.access()).get("sid").asString(), stale.access()).code());

        Session fresh = login(account);
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), fresh.access()).status());
    }

    @Test
    void aTokenWithoutAuthTimeCountsAsOld() throws Exception {
        Account account = newMember();
        Session s = login(account);
        // an access token minted the way it was before the claim existed: same session, signed with the same key, no auth_time
        long now = clock.instant().getEpochSecond();
        String header = b64("{\"alg\":\"HS256\",\"typ\":\"at+jwt\"}");
        String payload = b64("{\"iss\":\"shelftap\",\"sub\":\"" + account.id() + "\",\"iat\":" + now + ",\"exp\":" + (now + 600)
                + ",\"aud\":[\"shelftap-api\"],\"role\":\"MEMBER\",\"amr\":[\"pwd\"],\"sid\":\"" + claims(s.access()).get("sid").asString() + "\"}");
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(java.util.Base64.getDecoder().decode(JWT_KEY), "HmacSHA256"));
        String signature = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((header + "." + payload).getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        String noClaim = header + "." + payload + "." + signature;

        assertEquals(200, get("/api/me", noClaim).status(), "the token is valid");
        assertEquals("STEP_UP_REQUIRED", get("/api/me/history", noClaim).code());
    }

    static String b64(String json) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
