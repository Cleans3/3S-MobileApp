package shelftap.server;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "Forgot password" from the login screen: email, code, new password; the answer never tells a member from a stranger. */
class ForgotPasswordTest extends IntegrationTest {
    static final String NEW = "a forgotten then found passphrase";

    Res forgot(String email) throws Exception {
        return post("/api/recovery/forgot", Map.of("email", email), null);
    }

    Res complete(String email, String code, String password) throws Exception {
        return post("/api/recovery/forgot/complete", Map.of("email", email, "code", code, "newPassword", password), null);
    }

    @Test
    void aMemberGetsACodeAndSetsANewPasswordEvenInsideTheTenDays() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        Session other = login(account);
        assertEquals(204, changePassword(phone, account, account.password(), PasswordFlowsTest.NEXT).status());
        assertEquals("PASSWORD_CHANGE_TOO_SOON", post("/api/me/password/code", null, phone.access()).code(), "the normal route is closed");
        clock.advance(Duration.ofSeconds(61));

        Res sent = forgot(account.email().toUpperCase());
        assertEquals(202, sent.status(), sent.body().toString());
        assertEquals(60, sent.body().get("resendAfter").asInt());
        assertEquals(600, sent.body().get("expiresIn").asInt());
        String code = mailer.lastCode(account.email());
        assertTrue(code != null && code.matches("\\d{6}"));

        assertEquals(204, complete(account.email(), code, NEW).status());
        assertTrue(passwords.matches(NEW, members.findById(account.id()).orElseThrow().passwordHash));
        assertEquals(401, post("/api/auth/login", Map.of("email", account.email(), "password", PasswordFlowsTest.NEXT, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals(200, post("/api/auth/login", Map.of("email", account.email(), "password", NEW, "deviceId", UUID.randomUUID().toString()), null).status());
        for (Session s : new Session[]{phone, other}) {
            assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null).code());
            assertEquals(401, get("/api/me", s.access()).status());
        }
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'PASSWORD_RECOVERY' and target = :t").param("t", account.id().toString()).query(Long.class).single());
        assertFalse(mailer.last(account.email()).text().contains("/account/recover"), "the confirmation has no link");
        assertEquals("CODE_EXPIRED", complete(account.email(), code, PasswordFlowsTest.THIRD).code(), "the code is single use");
    }

    @Test
    void anUnknownEmailGetsTheSameAnswerNoMailAndCodeExpired() throws Exception {
        String stranger = "nobody-" + UUID.randomUUID() + "@example.test";
        Res sent = forgot(stranger);
        assertEquals(202, sent.status());
        assertEquals(60, sent.body().get("resendAfter").asInt());
        assertEquals(600, sent.body().get("expiresIn").asInt());
        assertTrue(mailer.to(stranger).isEmpty());
        assertEquals("CODE_EXPIRED", complete(stranger, "123456", NEW).code());
        assertEquals(429, forgot(stranger).status(), "the throttle runs for strangers too, like for members");
        assertEquals("VALIDATION_FAILED", forgot("not-an-email").code());
        assertEquals("VALIDATION_FAILED", post("/api/recovery/forgot", Map.of(), null).code());
    }

    @Test
    void sendsAreThrottledAndAMailFailureStoresNothing() throws Exception {
        Account account = newMember();
        assertEquals(202, forgot(account.email()).status());
        assertEquals(429, forgot(account.email()).status());
        clock.advance(Duration.ofSeconds(61));
        mailer.fail = true;
        try {
            assertEquals("MAIL_UNAVAILABLE", forgot(account.email()).code());
        } finally {
            mailer.fail = false;
        }
        assertEquals(202, forgot(account.email()).status(), "a refused mail cost no throttle slot");
    }

    @Test
    void aWrongOrWeakAttemptCountsButLeavesTheCodeUsableAndFiveBurnIt() throws Exception {
        Account account = newMember();
        assertEquals(202, forgot(account.email()).status());
        String code = mailer.lastCode(account.email());
        String wrong = RegistrationTest.wrongCodeFor(code);

        Res bad = complete(account.email(), wrong, NEW);
        assertEquals("CODE_INVALID", bad.code());
        assertEquals(4, bad.body().get("attemptsLeft").asInt());
        assertEquals("PASSWORD_TOO_WEAK", complete(account.email(), code, "Password-Password-1").code());
        assertEquals("VALIDATION_FAILED", complete(account.email(), code, "short").code());
        assertEquals("VALIDATION_FAILED", complete(account.email(), "12ab56", NEW).code());
        assertEquals(204, complete(account.email(), code, NEW).status(), "the code survived the policy failure");

        Account second = newMember();
        assertEquals(202, forgot(second.email()).status());
        String code2 = mailer.lastCode(second.email());
        for (int i = 0; i < 5; i++) {
            assertEquals("CODE_INVALID", complete(second.email(), RegistrationTest.wrongCodeFor(code2), NEW).code());
        }
        assertEquals("CODE_EXPIRED", complete(second.email(), code2, NEW).code(), "five wrong tries burn the code");
    }

    @Test
    void aMemberWithNoLiveCodeAndATokenlessCodeFromAnotherPurposeAreRefused() throws Exception {
        Account account = newMember();
        assertEquals("CODE_EXPIRED", complete(account.email(), "123456", NEW).code());
        Session phone = login(account);
        assertEquals(202, post("/api/me/password/code", null, phone.access()).status());
        String changeCode = mailer.lastCode(account.email());
        assertEquals("CODE_EXPIRED", complete(account.email(), changeCode, NEW).code(), "a password-change code does not open recovery");
        assertNull(mailer.lastRecoveryToken(account.email()));
    }

    @Test
    void recoveryClearsAnAccountLockout() throws Exception {
        Account account = newMember();
        UUID device = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            post("/api/auth/login", Map.of("email", account.email(), "password", "nope" + i, "deviceId", device.toString()), null);
        }
        assertEquals("ACCOUNT_LOCKED", post("/api/auth/login", Map.of("email", account.email(), "password", NEW, "deviceId", device.toString()), null).code());
        assertEquals(202, forgot(account.email()).status());
        assertEquals(204, complete(account.email(), mailer.lastCode(account.email()), NEW).status());
        assertEquals(200, post("/api/auth/login", Map.of("email", account.email(), "password", NEW, "deviceId", device.toString()), null).status());
    }
}
