package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import shelftap.server.cccd.TestChip;
import shelftap.server.member.Member;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CCCD chip login end to end (server/API.md), against a test CSCA instead of Vietnam's. */
class CccdLoginTest extends IntegrationTest {
    static final TestChip.Authority STATE = TestChip.Authority.create(Instant.now());

    @DynamicPropertySource
    static void csca(DynamicPropertyRegistry registry) {
        try {
            Path pem = Files.createTempFile("test-csca", ".pem");
            pem.toFile().deleteOnExit();
            Files.writeString(pem, STATE.cscaPem());
            registry.add("shelftap.cccd.csca", () -> pem.toUri().toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A desk-verified member, their ID card, and a phone they signed in on with the password. */
    record Holder(Account account, String cccd, TestChip chip, Session password) {
    }

    Holder holder() throws Exception {
        Account account = newMember();
        String cccd = members.findById(account.id()).orElseThrow().cccd;
        return new Holder(account, cccd, TestChip.idCard(STATE, cccd), login(account));
    }

    String nonce() throws Exception {
        Res res = post("/api/auth/cccd/challenge", null, null);
        assertEquals(200, res.status(), String.valueOf(res.body()));
        return res.body().get("nonce").asString();
    }

    static Map<String, Object> body(TestChip chip, String nonce, UUID device) {
        Base64.Encoder base64 = Base64.getEncoder();
        Map<String, Object> body = new HashMap<>();
        body.put("nonce", nonce);
        body.put("sod", base64.encodeToString(chip.sod));
        body.put("dg1", base64.encodeToString(chip.dg1));
        body.put("dg15", base64.encodeToString(chip.dg15));
        body.put("signature", base64.encodeToString(chip.sign(Base64.getDecoder().decode(nonce))));
        body.put("deviceId", device.toString());
        return body;
    }

    Res send(Map<String, Object> body) throws Exception {
        return post("/api/auth/cccd", body, null);
    }

    Res tap(TestChip chip, UUID device) throws Exception {
        return send(body(chip, nonce(), device));
    }

    Session cccdSession(Holder holder) throws Exception {
        Res res = tap(holder.chip(), holder.password().device());
        assertEquals(200, res.status(), String.valueOf(res.body()));
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(),
                holder.password().device(), res.body());
    }

    static String masked(String cccd) {
        return "********" + cccd.substring(8);
    }

    long audits(UUID device, String outcome) {
        return jdbc.sql("select count(*) from audit_log where action = 'CCCD_AUTH' and device_id = :d and outcome = :o")
                .param("d", device.toString()).param("o", outcome).query(Long.class).single();
    }

    long sessionsOf(Account account) {
        return jdbc.sql("select count(*) from refresh_token where subject_id = :m and method = 'CCCD'")
                .param("m", account.id()).query(Long.class).single();
    }

    static void refused(Res res, int status, String code) {
        assertEquals(status, res.status(), String.valueOf(res.body()));
        assertEquals(code, res.code());
    }

    @Test
    void theNonceIsEightBytes() throws Exception {
        assertEquals(8, Base64.getDecoder().decode(nonce()).length);
        assertTrue(jdbc.sql("select count(*) from audit_log where action = 'CCCD_CHALLENGE' and outcome = 'OK'")
                .query(Long.class).single() > 0);
    }

    @Test
    void aGenuineIdCardOnATrustedPhoneLogsTheMemberIn() throws Exception {
        Holder holder = holder();
        Session session = cccdSession(holder);

        JsonNode claims = claims(session.access());
        assertEquals(1, claims.get("amr").size());
        assertEquals("cccd", claims.get("amr").get(0).asString());
        assertEquals(holder.account().id().toString(), claims.get("sub").asString());
        assertEquals(200, get("/api/me", session.access()).status());

        JsonNode sessions = get("/api/me/sessions", holder.password().access()).body();
        assertEquals("CCCD", sessions.valueStream().filter(s -> s.get("sessionId").asString().equals(claims.get("sid").asString()))
                .findFirst().orElseThrow().get("method").asString());

        assertEquals(masked(holder.cccd()), jdbc.sql("select target from audit_log where action = 'CCCD_AUTH' and outcome = 'OK' and actor_id = :m")
                .param("m", holder.account().id().toString()).query(String.class).single());
        assertEquals(0L, jdbc.sql("select count(*) from audit_log where target like :n or outcome like :n")
                .param("n", "%" + holder.cccd() + "%").query(Long.class).single(), "the full number is never written");

        Res refreshed = post("/api/auth/refresh", Map.of("refreshToken", session.refresh(), "deviceId", session.device().toString()), null);
        assertEquals("cccd", claims(refreshed.body().get("accessToken").asString()).get("amr").get(0).asString());
    }

    @Test
    void aCccdSessionNeitherSpendsNorReadsPersonalData() throws Exception {
        Session session = cccdSession(holder());
        refused(post("/api/me/topups", Map.of("amountVnd", 10_000), session.access()), 403, "STEP_UP_REQUIRED");
        refused(post("/api/me/fines/" + UUID.randomUUID() + "/pay-from-balance", null, session.access()), 403, "STEP_UP_REQUIRED");
        refused(get("/api/me/history", session.access()), 403, "STEP_UP_REQUIRED");
        refused(put("/api/me/privacy", Map.of("historyEnabled", false), session.access()), 403, "STEP_UP_REQUIRED");
        refused(get("/api/me/export", session.access()), 403, "STEP_UP_REQUIRED");
    }

    /** Like a card session: the one-time app password does not block circulation. */
    @Test
    void aMemberWhoMustChangeThePasswordStillSeesLoansWithTheIdCard() throws Exception {
        Holder holder = holder();
        jdbc.sql("update member set must_change_password = true where id = :m").param("m", holder.account().id()).update();
        Res login = tap(holder.chip(), holder.password().device());
        assertEquals(true, login.body().get("mustChangePassword").asBoolean());
        String access = login.body().get("accessToken").asString();
        assertEquals(200, get("/api/me/loans", access).status());
        refused(get("/api/me/loans", holder.password().access()), 403, "PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    void theAnnualFeeIsNeverCollected() throws Exception {
        Holder holder = holder();
        LocalDate due = LocalDate.now(clock).minusDays(1);
        jdbc.sql("update member set balance_vnd = 500000, fee_paid_until = :d where id = :m")
                .param("d", due).param("m", holder.account().id()).update();
        cccdSession(holder);
        Member member = members.findById(holder.account().id()).orElseThrow();
        assertEquals(500_000, member.balanceVnd);
        assertEquals(due, member.feePaidUntil);
    }

    @Test
    void aNonceWorksOnceAndForSixtySeconds() throws Exception {
        Holder holder = holder();
        UUID device = holder.password().device();
        Map<String, Object> body = body(holder.chip(), nonce(), device);
        assertEquals(200, send(body).status());
        refused(send(body), 401, "CHALLENGE_EXPIRED");

        Map<String, Object> late = body(holder.chip(), nonce(), device);
        clock.advance(Duration.ofSeconds(61));
        refused(send(late), 401, "CHALLENGE_EXPIRED");

        Map<String, Object> unknown = body(holder.chip(), Base64.getEncoder().encodeToString(new byte[8]), device);
        refused(send(unknown), 401, "CHALLENGE_EXPIRED");
        assertEquals(3, audits(device, "CHALLENGE_EXPIRED"));
    }

    @Test
    void chipDataThatDoesNotVerifyIsRefusedAndSpendsTheNonce() throws Exception {
        Holder holder = holder();
        UUID device = holder.password().device();
        Base64.Encoder base64 = Base64.getEncoder();
        TestChip forged = TestChip.idCard(TestChip.Authority.create(Instant.now()), holder.cccd());
        TestChip other = TestChip.idCard(STATE, "001099009999");

        byte[] badSod = holder.chip().sod.clone();
        badSod[badSod.length - 5] ^= 1;
        Map<String, Object> sod = body(holder.chip(), nonce(), device);
        sod.put("sod", base64.encodeToString(badSod));
        refused(send(sod), 401, "CCCD_AUTH_FAILED");
        assertEquals(1, audits(device, "BAD_SOD"));
        refused(send(sod), 401, "CHALLENGE_EXPIRED");

        refused(tap(forged, device), 401, "CCCD_AUTH_FAILED");
        assertEquals(1, audits(device, "UNTRUSTED_CSCA"));

        Map<String, Object> dg1 = body(holder.chip(), nonce(), device);
        dg1.put("dg1", base64.encodeToString(other.dg1));
        refused(send(dg1), 401, "CCCD_AUTH_FAILED");
        assertEquals(1, audits(device, "HASH_MISMATCH"));

        Map<String, Object> aa = body(holder.chip(), nonce(), device);
        aa.put("signature", base64.encodeToString(holder.chip().sign(new byte[8])));
        refused(send(aa), 401, "CCCD_AUTH_FAILED");
        assertEquals(1, audits(device, "BAD_AA"));

        assertEquals(0, sessionsOf(holder.account()));
    }

    @Test
    void anUnknownOrUnverifiedNumberIsNotRegistered() throws Exception {
        Holder holder = holder();
        UUID device = holder.password().device();
        refused(tap(TestChip.idCard(STATE, "001099008888"), device), 403, "CCCD_NOT_REGISTERED");
        refused(tap(TestChip.withDocument(STATE, "P<", holder.cccd()), device), 403, "CCCD_NOT_REGISTERED");

        jdbc.sql("update member set identity_verified = false where id = :m").param("m", holder.account().id()).update();
        refused(tap(holder.chip(), device), 403, "CCCD_NOT_REGISTERED");
        assertEquals(3, audits(device, "NOT_REGISTERED"));
        assertEquals(0, sessionsOf(holder.account()));
    }

    @Test
    void aPhoneWithoutAPasswordLoginIsNotTrusted() throws Exception {
        Holder holder = holder();
        UUID finderPhone = UUID.randomUUID();
        refused(tap(holder.chip(), finderPhone), 403, "DEVICE_NOT_TRUSTED");
        assertEquals(1, audits(finderPhone, "DENIED_UNTRUSTED_DEVICE"));
        assertEquals(0, sessionsOf(holder.account()));
        // the ID card does not make the phone trusted, only the password does
        refused(tap(holder.chip(), finderPhone), 403, "DEVICE_NOT_TRUSTED");
    }

    @Test
    void aSuspendedMemberLogsInAsWithThePassword() throws Exception {
        Holder holder = holder();
        jdbc.sql("update member set status = 'SUSPENDED' where id = :m").param("m", holder.account().id()).update();
        Session session = cccdSession(holder);
        assertEquals("SUSPENDED", get("/api/me", session.access()).body().get("status").asString());
        assertEquals(1, audits(session.device(), "SUSPENDED"));
    }

    @Test
    void fieldsThatAreNotBase64OrTooLongAreRefused() throws Exception {
        Holder holder = holder();
        UUID device = holder.password().device();
        String nonce = nonce();
        Map<String, Integer> limits = Map.of("sod", 8192, "dg1", 256, "dg15", 1024, "signature", 512);
        for (Map.Entry<String, Integer> limit : limits.entrySet()) {
            Map<String, Object> tooLong = body(holder.chip(), nonce, device);
            tooLong.put(limit.getKey(), Base64.getEncoder().encodeToString(new byte[limit.getValue() + 1]));
            refused(send(tooLong), 400, "VALIDATION_FAILED");
        }
        Map<String, Object> garbled = body(holder.chip(), nonce, device);
        garbled.put("dg1", "not base64!");
        refused(send(garbled), 400, "VALIDATION_FAILED");
        garbled.remove("dg1");
        refused(send(garbled), 400, "VALIDATION_FAILED");
    }
}
