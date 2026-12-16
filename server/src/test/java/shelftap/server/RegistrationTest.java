package shelftap.server;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Self-registration (API.md): email, code, password. The account exists only after the last step. */
class RegistrationTest extends IntegrationTest {
    static final String STRONG = "an unremarkable sentence 42";

    static String freshEmail() {
        return "reg-" + randomHex(5).toLowerCase() + "@test.example";
    }

    Res requestCode(String email) throws Exception {
        return post("/api/register/email", Map.of("email", email), null);
    }

    Res verify(String email, String code) throws Exception {
        return post("/api/register/verify", Map.of("email", email, "code", code), null);
    }

    Res complete(String token, String password) throws Exception {
        return post("/api/register/complete", Map.of("registrationToken", token, "fullName", "Tran Thi Reader", "password", password,
                "deviceId", UUID.randomUUID().toString(), "deviceName", "Pixel test"), null);
    }

    String verifiedToken(String email) throws Exception {
        assertEquals(202, requestCode(email).status());
        Res verified = verify(email, mailer.lastCode(email));
        assertEquals(200, verified.status(), verified.body().toString());
        return verified.body().get("registrationToken").asString();
    }

    long members(String email) {
        return jdbc.sql("select count(*) from member where lower(email) = :e").param("e", email.toLowerCase()).query(Long.class).single();
    }

    static String wrongCodeFor(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    @Test
    void theWholeFlowCreatesAnUnverifiedReaderAndLogsThemIn() throws Exception {
        String email = freshEmail();
        Res sent = requestCode(email);
        assertEquals(202, sent.status());
        assertEquals(60, sent.body().get("resendAfter").asInt());
        assertEquals(600, sent.body().get("expiresIn").asInt());
        String code = mailer.lastCode(email);
        assertNotNull(code);
        assertEquals(6, code.length());
        assertEquals(0, members(email), "no member row after the first step");
        String stored = jdbc.sql("select code_hash from email_code where purpose = 'REGISTER' and email = :e").param("e", email).query(String.class).single();
        assertEquals(64, stored.length());
        assertNotEquals(code, stored, "only a hash of the code is stored");

        Res verified = verify(email, code);
        assertEquals(200, verified.status());
        assertEquals(900, verified.body().get("expiresIn").asInt());
        String token = verified.body().get("registrationToken").asString();
        assertEquals(43, token.length(), "32 random bytes, base64url");
        assertEquals(0, members(email), "no member row after the second step either");
        assertEquals(64, jdbc.sql("select token_hash from account_token where kind = 'REGISTRATION' and email = :e").param("e", email).query(String.class).single().length());

        Res done = complete(token, STRONG);
        assertEquals(201, done.status(), done.body().toString());
        assertEquals(1, members(email));
        JsonNode claims = claims(done.body().get("accessToken").asString());
        assertEquals("pwd", claims.get("amr").get(0).asString());
        assertEquals(false, done.body().get("mustChangePassword").asBoolean());

        Res me = get("/api/me", done.body().get("accessToken").asString());
        assertEquals(200, me.status());
        assertEquals(false, me.body().get("identityVerified").asBoolean());
        assertEquals("PUBLIC", me.body().get("memberType").asString());
        assertEquals("ACTIVE", me.body().get("status").asString());
        assertEquals(0, me.body().get("balanceVnd").asLong());
        assertEquals(true, me.body().get("historyEnabled").asBoolean());
        assertEquals(java.time.LocalDate.now(clock).toString(), me.body().get("feePaidUntil").asString());
        assertTrue(me.body().get("passwordChangedAt").isNull());
        assertTrue(me.body().get("nextPasswordChangeAt").isNull());

        var row = jdbc.sql("select date_of_birth, phone, cccd_enc, must_change_password from member where lower(email) = :e").param("e", email)
                .query((rs, n) -> new Object[]{rs.getObject(1), rs.getString(2), rs.getBytes(3), rs.getBoolean(4)}).single();
        assertNull(row[0]);
        assertNull(row[1]);
        assertNull(row[2]);
        assertEquals(false, row[3]);
        UUID id = jdbc.sql("select id from member where lower(email) = :e").param("e", email).query(UUID.class).single();
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'MEMBER_SELF_REGISTER' and target = :t")
                .param("t", id.toString()).query(Long.class).single());
        assertEquals(1, jdbc.sql("select count(*) from trusted_device where member_id = (select id from member where lower(email) = :e)").param("e", email).query(Long.class).single());

        // The password works for a normal login, and the code and the token are used up.
        assertEquals(200, post("/api/auth/login", Map.of("email", email, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals("CODE_EXPIRED", verify(email, code).code());
        assertEquals("REGISTRATION_EXPIRED", complete(token, STRONG).code(), "the token is single use");

        // Not verified yet: no loans, but reserving and the catalog stay open.
        TitleFixture book = newTitle(1);
        Res loan = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), done.body().get("accessToken").asString());
        assertEquals(403, loan.status());
        assertEquals("IDENTITY_NOT_VERIFIED", loan.code());
        assertEquals(200, get("/api/me/wallet", done.body().get("accessToken").asString()).status());
        assertEquals(200, get("/api/titles", done.body().get("accessToken").asString()).status());
    }

    @Test
    void theEmailIsKeptLowerCaseAndLoginIgnoresCase() throws Exception {
        String email = freshEmail();
        String mixed = email.replace("reg-", "Reg-").replace("@test", "@Test");
        String token = verifiedToken(mixed);
        assertEquals(201, complete(token, STRONG).status());
        assertEquals(email, jdbc.sql("select email from member where lower(email) = :e").param("e", email).query(String.class).single());
        assertEquals(200, post("/api/auth/login", Map.of("email", mixed, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
    }

    @Test
    void anExistingMemberGetsTheSameAnswerAndNoCode() throws Exception {
        Account member = newMember();
        String fresh = freshEmail();
        Res existing = requestCode(member.email());
        Res unknown = requestCode(fresh);
        assertEquals(202, existing.status());
        assertEquals(unknown.body(), existing.body(), "no enumeration: same status and shape");
        assertNull(mailer.lastCode(member.email()), "a member is told to log in, not given a code");
        assertEquals(1, mailer.to(member.email()).size());
        assertTrue(mailer.last(member.email()).text().contains("đăng nhập"));
        assertEquals(0, jdbc.sql("select count(*) from email_code where email = :e").param("e", member.email()).query(Long.class).single());
        assertEquals("CODE_EXPIRED", verify(member.email(), "123456").code());
        // The throttle is the same for both, so it cannot tell them apart either.
        assertEquals(429, requestCode(member.email()).status());
        assertEquals(429, requestCode(fresh).status());
    }

    @Test
    void aBadEmailOrCodeShapeIsRefusedBeforeAnythingIsStored() throws Exception {
        assertEquals("VALIDATION_FAILED", post("/api/register/email", Map.of("email", "not-an-email"), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/register/email", Map.of("email", ""), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/register/email", Map.of("email", "a".repeat(250) + "@t.example"), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/register/email", Map.of(), null).code());
        String email = freshEmail();
        assertEquals(202, requestCode(email).status());
        String code = mailer.lastCode(email);
        for (String bad : new String[]{"12345", "1234567", "12345a", " 12345"}) {
            assertEquals("VALIDATION_FAILED", verify(email, bad).code(), bad);
        }
        assertEquals(200, verify(email, code).status(), "the malformed tries did not count against the code");
    }

    @Test
    void fiveWrongCodesBurnItEvenForTheRightCode() throws Exception {
        String email = freshEmail();
        requestCode(email);
        String code = mailer.lastCode(email);
        String wrong = wrongCodeFor(code);
        for (int left = 4; left >= 0; left--) {
            Res res = verify(email, wrong);
            assertEquals(400, res.status());
            assertEquals("CODE_INVALID", res.code());
            assertEquals(left, res.body().get("attemptsLeft").asInt());
        }
        assertEquals("CODE_EXPIRED", verify(email, code).code(), "burned");
        assertEquals(0, members(email));
    }

    @Test
    void aCodeExpiresAfterTenMinutes() throws Exception {
        String email = freshEmail();
        requestCode(email);
        String code = mailer.lastCode(email);
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        assertEquals("CODE_EXPIRED", verify(email, code).code());
    }

    @Test
    void aNewCodeReplacesTheOldOne() throws Exception {
        String email = freshEmail();
        requestCode(email);
        String first = mailer.lastCode(email);
        clock.advance(Duration.ofSeconds(61));
        assertEquals(202, requestCode(email).status());
        String second = mailer.lastCode(email);
        org.junit.jupiter.api.Assumptions.assumeTrue(!first.equals(second), "one in a million: the same code twice");
        assertEquals("CODE_INVALID", verify(email, first).code());
        assertEquals(200, verify(email, second).status());
    }

    @Test
    void sendsAreThrottledPerEmailOneAMinuteAndFiveAnHour() throws Exception {
        String email = freshEmail();
        assertEquals(202, requestCode(email).status());
        Res soon = requestCode(email);
        assertEquals(429, soon.status());
        assertEquals("RATE_LIMITED", soon.code());
        int wait = Integer.parseInt(soon.header("Retry-After"));
        assertTrue(wait >= 1 && wait <= 60, "Retry-After " + wait);
        assertEquals(1, mailer.to(email).size(), "the refused request sent nothing");
        for (int i = 2; i <= 5; i++) {
            clock.advance(Duration.ofSeconds(61));
            assertEquals(202, requestCode(email).status(), "send " + i);
        }
        clock.advance(Duration.ofSeconds(61));
        Res sixth = requestCode(email);
        assertEquals(429, sixth.status());
        assertTrue(Integer.parseInt(sixth.header("Retry-After")) > 60, "the hourly cap, not the minute one");
        clock.advance(Duration.ofHours(1));
        assertEquals(202, requestCode(email).status());
        assertNotNull(requestCode(freshEmail()).body().get("resendAfter"), "another email has its own budget");
    }

    @Test
    void aRefusedMailStoresNothingAndCostsNoThrottle() throws Exception {
        String email = freshEmail();
        mailer.fail = true;
        try {
            Res res = requestCode(email);
            assertEquals(503, res.status());
            assertEquals("MAIL_UNAVAILABLE", res.code());
        } finally {
            mailer.fail = false;
        }
        assertEquals(0, jdbc.sql("select count(*) from email_code where email = :e").param("e", email).query(Long.class).single());
        assertEquals(0, jdbc.sql("select count(*) from email_code_send where email = :e").param("e", email).query(Long.class).single());
        assertEquals(202, requestCode(email).status(), "retry at once");
    }

    @Test
    void aWeakOrShortPasswordLeavesTheTokenUsable() throws Exception {
        String email = freshEmail();
        String token = verifiedToken(email);
        assertEquals("VALIDATION_FAILED", complete(token, "short").code());
        assertEquals("PASSWORD_TOO_WEAK", complete(token, "Password-Password-1").code());
        assertEquals("PASSWORD_TOO_WEAK", complete(token, "my login is " + email.split("@")[0] + " today").code(), "the email counts as a context word");
        assertEquals("VALIDATION_FAILED", post("/api/register/complete", Map.of("registrationToken", token, "fullName", "   ", "password", STRONG,
                "deviceId", UUID.randomUUID().toString()), null).code());
        assertEquals(0, members(email));
        assertEquals(201, complete(token, STRONG).status(), "still usable");
        assertEquals("REGISTRATION_EXPIRED", complete(token, STRONG).code());
    }

    @Test
    void aTokenExpiresAfterFifteenMinutesAndAnUnknownOneIsRefused() throws Exception {
        String email = freshEmail();
        String token = verifiedToken(email);
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertEquals("REGISTRATION_EXPIRED", complete(token, STRONG).code());
        assertEquals("REGISTRATION_EXPIRED", complete("A".repeat(43), STRONG).code());
        assertEquals(0, members(email));
    }

    @Test
    void aSecondVerificationReplacesTheFirstToken() throws Exception {
        String email = freshEmail();
        String first = verifiedToken(email);
        clock.advance(Duration.ofSeconds(61));
        String second = verifiedToken(email);
        assertEquals("REGISTRATION_EXPIRED", complete(first, STRONG).code());
        assertEquals(201, complete(second, STRONG).status());
    }

    @Test
    void anEmailThatBecameAMemberMeanwhileIsAConflict() throws Exception {
        Account member = newMember();
        String token = verifiedTokenByInsert(member.email());
        Res res = complete(token, STRONG);
        assertEquals(409, res.status());
        assertEquals("CONFLICT", res.code());
        assertEquals(1, members(member.email()));
    }

    /** The race: the email was free at verification and a member exists by the time the password arrives. */
    String verifiedTokenByInsert(String email) {
        // issue a registration token straight in the table, as verify would have, for an email that is already a member
        String token = "T" + randomHex(21).toLowerCase().replace("0", "x");
        jdbc.sql("insert into account_token (token_hash, kind, email, member_id, expires_at) values (:h, 'REGISTRATION', :e, null, :x)")
                .param("h", shelftap.server.security.Hashing.sha256Hex(token)).param("e", email)
                .param("x", java.time.OffsetDateTime.ofInstant(clock.instant().plusSeconds(600), java.time.ZoneOffset.UTC)).update();
        return token;
    }

    @Test
    void aRegistrationTokenIsNotARecoveryToken() throws Exception {
        String token = verifiedToken(freshEmail());
        assertEquals("RECOVERY_INVALID", post("/api/recovery/code", Map.of("token", token), null).code());
        assertFalse(token.isBlank());
    }
}
