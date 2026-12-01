package shelftap.server;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Access tokens are typed (`at+jwt`) and for one audience (RFC 9068, RFC 8725). A token signed with the right key but of another kind is refused. */
class TokenShapeTest extends IntegrationTest {
    static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** A token signed with the server's own key, so only its shape can make it fail. */
    String signed(String header, String audienceJson, UUID member, String sid) throws Exception {
        long now = clock.instant().getEpochSecond();
        String payload = b64("{\"iss\":\"shelftap\"," + audienceJson + "\"sub\":\"" + member + "\",\"iat\":" + now + ",\"exp\":" + (now + 600)
                + ",\"role\":\"MEMBER\",\"amr\":[\"pwd\"],\"sid\":\"" + sid + "\",\"auth_time\":" + now + "}");
        String h = b64(header);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(JWT_KEY), "HmacSHA256"));
        return h + "." + payload + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((h + "." + payload).getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void theTokenTheServerIssuesIsTypedAndHasAnAudience() throws Exception {
        Session s = login(newMember());
        String header = new String(Base64.getUrlDecoder().decode(s.access().split("\\.")[0]), StandardCharsets.UTF_8);
        assertEquals("at+jwt", json.readTree(header).get("typ").asString());
        assertEquals("HS256", json.readTree(header).get("alg").asString());
        var aud = claims(s.access()).get("aud"); // a single audience is written as a string (RFC 7519 4.1.3)
        assertEquals("shelftap-api", aud.isArray() ? aud.get(0).asString() : aud.asString());
    }

    @Test
    void onlyTheRightShapeIsAccepted() throws Exception {
        Account account = newMember();
        Session s = login(account);
        String sid = claims(s.access()).get("sid").asString();
        String good = "{\"alg\":\"HS256\",\"typ\":\"at+jwt\"}";
        String aud = "\"aud\":[\"shelftap-api\"],";

        assertEquals(200, get("/api/me", signed(good, aud, account.id(), sid)).status(), "the right shape passes (the helper is sound)");
        assertEquals("TOKEN_INVALID", get("/api/me", signed("{\"alg\":\"HS256\",\"typ\":\"JWT\"}", aud, account.id(), sid)).code(), "another typ");
        assertEquals("TOKEN_INVALID", get("/api/me", signed("{\"alg\":\"HS256\"}", aud, account.id(), sid)).code(), "no typ");
        assertEquals("TOKEN_INVALID", get("/api/me", signed(good, "", account.id(), sid)).code(), "no audience");
        assertEquals("TOKEN_INVALID", get("/api/me", signed(good, "\"aud\":[\"another-service\"],", account.id(), sid)).code(), "another audience");
        assertEquals("TOKEN_INVALID", get("/api/me", signed(good, "\"aud\":\"another-service\",", account.id(), sid)).code(), "another audience as a string");
    }
}
