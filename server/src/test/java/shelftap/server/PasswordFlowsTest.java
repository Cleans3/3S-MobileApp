package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.account.EmailCodes;
import shelftap.server.member.Member;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The member password change (email code, 10-day rule, notification) and the recovery link that bypasses the rule. */
class PasswordFlowsTest extends IntegrationTest {
    static final String NEXT = "a brand new passphrase";
    static final String THIRD = "yet another long passphrase 7";

    @org.springframework.beans.factory.annotation.Autowired
    EmailCodes codes;

    Res change(Session s, String current, String next, String code) throws Exception {
        return post("/api/me/password", Map.of("currentPassword", current, "newPassword", next, "code", code), s.access());
    }

    Member member(Account a) {
        return members.findById(a.id()).orElseThrow();
    }

    /** A fresh code that skips the 60 s throttle, for tests that need a code while the 10-day rule is closed. */
    String issued(Account a) {
        return codes.issue(EmailCodes.Purpose.PASSWORD_CHANGE, a.email());
    }

    // --- the code ---

    @Test
    void theCodeMailGoesToTheMemberAndTheFormNeedsIt() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        Res sent = post("/api/me/password/code", null, phone.access());
        assertEquals(202, sent.status());
        assertEquals(60, sent.body().get("resendAfter").asInt());
        assertEquals(600, sent.body().get("expiresIn").asInt());
        String code = mailer.lastCode(account.email());
        assertNotNull(code);

        assertEquals("VALIDATION_FAILED", post("/api/me/password", Map.of("currentPassword", account.password(), "newPassword", NEXT), phone.access()).code(),
                "no code: refused by validation");
        assertEquals("VALIDATION_FAILED", change(phone, account.password(), NEXT, "12ab56").code());
        assertEquals(401, post("/api/me/password/code", null, null).status());
        assertEquals(204, change(phone, account.password(), NEXT, code).status());
        assertEquals("CODE_EXPIRED", change(phone, NEXT, THIRD, code).code(), "a code is single use");
    }

    @Test
    void aWrongCodeCountsAndFiveBurnTheCode() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        post("/api/me/password/code", null, phone.access());
        String code = mailer.lastCode(account.email());
        String wrong = RegistrationTest.wrongCodeFor(code);
        for (int left = 4; left >= 0; left--) {
            Res res = change(phone, account.password(), NEXT, wrong);
            assertEquals(400, res.status());
            assertEquals("CODE_INVALID", res.code());
            assertEquals(left, res.body().get("attemptsLeft").asInt());
        }
        assertEquals("CODE_EXPIRED", change(phone, account.password(), NEXT, code).code(), "burned");
        assertTrue(passwords.matches(account.password(), member(account).passwordHash), "nothing changed");
    }

    @Test
    void theCodeIsCheckedFirstThenThePasswordThenThePolicyAndOnlySuccessUsesItUp() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        post("/api/me/password/code", null, phone.access());
        String code = mailer.lastCode(account.email());
        String wrong = RegistrationTest.wrongCodeFor(code);

        assertEquals("CODE_INVALID", change(phone, "wrong current", NEXT, wrong).code(), "code before password");
        assertEquals("INVALID_CREDENTIALS", change(phone, "wrong current", NEXT, code).code());
        assertEquals("PASSWORD_TOO_WEAK", change(phone, account.password(), "Password-Password-1", code).code());
        assertEquals("VALIDATION_FAILED", change(phone, account.password(), account.password(), code).code());
        assertEquals(204, change(phone, account.password(), NEXT, code).status(), "the same code still works after those mistakes");
    }

    @Test
    void aCodeExpiresAfterTenMinutes() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        post("/api/me/password/code", null, phone.access());
        String code = mailer.lastCode(account.email());
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        Session again = login(account); // the first access token is older than 15 minutes only after a long wait; log in anyway
        assertEquals("CODE_EXPIRED", change(again, account.password(), NEXT, code).code());
    }

    @Test
    void codeRequestsAreThrottledPerMember() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        assertEquals(202, post("/api/me/password/code", null, phone.access()).status());
        Res again = post("/api/me/password/code", null, phone.access());
        assertEquals(429, again.status());
        assertEquals("RATE_LIMITED", again.code());
        assertTrue(Integer.parseInt(again.header("Retry-After")) >= 1);
        mailer.fail = true;
        try {
            clock.advance(Duration.ofSeconds(61));
            assertEquals("MAIL_UNAVAILABLE", post("/api/me/password/code", null, phone.access()).code());
        } finally {
            mailer.fail = false;
        }
    }

    // --- the change, the 10-day rule, the notification ---

    @Test
    void aChangeMailsANotificationWithADeviceNameAndARecoveryLink() throws Exception {
        Account account = newMember();
        UUID device = UUID.randomUUID();
        Res login = post("/api/auth/login", Map.of("email", account.email(), "password", account.password(), "deviceId", device.toString(),
                "deviceName", "Galaxy S24 of Linh"), null);
        Session phone = new Session(login.body().get("accessToken").asString(), login.body().get("refreshToken").asString(), device, login.body());
        Instant before = clock.instant();
        assertEquals(204, changePassword(phone, account, account.password(), NEXT).status());

        Member m = member(account);
        assertEquals(before, m.passwordChangedAt);
        Res me = get("/api/me", phone.access());
        assertEquals(before.toString(), me.body().get("passwordChangedAt").asString());
        assertEquals(before.plus(Duration.ofDays(10)).toString(), me.body().get("nextPasswordChangeAt").asString());

        CapturingMailer.Sent notice = mailer.last(account.email());
        assertTrue(notice.subject().contains("đã được đổi"), notice.subject());
        assertTrue(notice.text().contains("Galaxy S24 of Linh"));
        assertTrue(notice.text().contains("Not you? Change password now"));
        assertTrue(notice.text().contains("https://library.test.example/account/recover?token="));
        assertFalse(notice.text().contains(NEXT), "the mail never carries the password");
        String token = mailer.lastRecoveryToken(account.email());
        assertNotNull(token);
        assertEquals(1, jdbc.sql("select count(*) from account_token where kind = 'RECOVERY' and member_id = :m").param("m", account.id()).query(Long.class).single());
        assertEquals(64, jdbc.sql("select token_hash from account_token where kind = 'RECOVERY' and member_id = :m").param("m", account.id()).query(String.class).single().length());
    }

    @Test
    void theTenDayRuleBlocksTheCodeAndTheFormUntilItIsOver() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        assertEquals(204, changePassword(phone, account, account.password(), NEXT).status());
        Instant next = clock.instant().plus(Duration.ofDays(10));

        Res soon = post("/api/me/password/code", null, phone.access());
        assertEquals(409, soon.status());
        assertEquals("PASSWORD_CHANGE_TOO_SOON", soon.code());
        assertEquals(next.toString(), soon.body().get("nextAllowedAt").asString());

        // A code the member already holds does not get round it either, and is not used up by the refusal.
        clock.advance(Duration.ofSeconds(61)); // past the send throttle of the code the change used
        String code = issued(account);
        Res form = change(phone, NEXT, THIRD, code);
        assertEquals(409, form.status());
        assertEquals("PASSWORD_CHANGE_TOO_SOON", form.code());
        assertEquals(next.toString(), form.body().get("nextAllowedAt").asString());

        clock.advance(Duration.between(clock.instant(), next.minusSeconds(1)));
        Session again = login(new Account(account.id(), account.email(), NEXT));
        assertEquals(409, post("/api/me/password/code", null, again.access()).status(), "one second early");
        clock.advance(Duration.ofSeconds(1));
        Session ontime = login(new Account(account.id(), account.email(), NEXT));
        assertTrue(get("/api/me", ontime.access()).body().get("nextPasswordChangeAt").isNull(), "may change now");
        assertEquals("CODE_EXPIRED", change(ontime, NEXT, THIRD, code).code(), "the code held for ten days is long dead");
        assertEquals(204, changePassword(ontime, new Account(account.id(), account.email(), NEXT), NEXT, THIRD).status());
    }

    @Test
    void theForcedFirstChangeNeedsACodeButNotTheTenDayWait() throws Exception {
        Account account = newMember(true, Member.Status.ACTIVE);
        Member m = member(account);
        m.passwordChangedAt = clock.instant(); // would block an ordinary change
        members.save(m);
        Session session = login(account);
        assertTrue(get("/api/me", session.access()).body().get("nextPasswordChangeAt").isNull());
        assertEquals(202, post("/api/me/password/code", null, session.access()).status(), "allowed while mustChangePassword");
        String code = mailer.lastCode(account.email());
        assertEquals("VALIDATION_FAILED", post("/api/me/password", Map.of("currentPassword", account.password(), "newPassword", NEXT), session.access()).code());
        assertEquals(204, change(session, account.password(), NEXT, code).status());
        assertEquals(false, member(account).mustChangePassword);
    }

    // --- recovery ---

    String recoveryToken(Account account) throws Exception {
        Session phone = login(account);
        assertEquals(204, changePassword(phone, account, account.password(), NEXT).status());
        String token = mailer.lastRecoveryToken(account.email());
        assertNotNull(token);
        return token;
    }

    String recoveryCode(String token, String email) throws Exception {
        Res sent = post("/api/recovery/code", Map.of("token", token), null);
        assertEquals(202, sent.status(), sent.body().toString());
        return mailer.lastCode(email);
    }

    @Test
    void theRecoveryLinkSetsANewPasswordInsideTheTenDaysAndEndsEverySession() throws Exception {
        Account account = newMember();
        Session other = login(account);
        Session phone = login(account);
        assertEquals(204, changePassword(phone, account, account.password(), NEXT).status());
        String token = mailer.lastRecoveryToken(account.email());
        assertEquals("PASSWORD_CHANGE_TOO_SOON", post("/api/me/password/code", null, phone.access()).code(), "the normal route is closed");
        Member locked = member(account);
        locked.mustChangePassword = true;
        members.save(locked);

        Res sent = post("/api/recovery/code", Map.of("token", token), null);
        assertEquals(202, sent.status());
        assertEquals(60, sent.body().get("resendAfter").asInt());
        String masked = sent.body().get("emailMasked").asString();
        assertEquals(account.email().charAt(0) + "***" + account.email().substring(account.email().indexOf('@')), masked);
        String code = mailer.lastCode(account.email());

        Instant when = clock.instant();
        assertEquals(204, post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", THIRD), null).status());
        Member m = member(account);
        assertTrue(passwords.matches(THIRD, m.passwordHash));
        assertEquals(when, m.passwordChangedAt);
        assertFalse(m.mustChangePassword);
        assertEquals(401, post("/api/auth/login", Map.of("email", account.email(), "password", NEXT, "deviceId", UUID.randomUUID().toString()), null).status());
        assertEquals(200, post("/api/auth/login", Map.of("email", account.email(), "password", THIRD, "deviceId", UUID.randomUUID().toString()), null).status());
        for (Session s : new Session[]{phone, other}) {
            assertEquals("TOKEN_INVALID", post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null).code());
            assertEquals(401, get("/api/me", s.access()).status(), "the access token dies with the session");
        }
        assertEquals(1, jdbc.sql("select count(*) from trusted_device where member_id = :m").param("m", account.id()).query(Long.class).single(),
                "only the login just made trusts a device");
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'PASSWORD_RECOVERY' and target = :t").param("t", account.id().toString()).query(Long.class).single());

        CapturingMailer.Sent confirmation = mailer.last(account.email());
        assertTrue(confirmation.subject().contains("đặt lại"));
        assertFalse(confirmation.text().contains("/account/recover"), "the confirmation has no link");
        assertEquals("RECOVERY_INVALID", post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", NEXT), null).code(), "single use");
        assertEquals("RECOVERY_INVALID", post("/api/recovery/code", Map.of("token", token), null).code());
    }

    @Test
    void recoveryClearsAnAccountLockout() throws Exception {
        Account account = newMember();
        String token = recoveryToken(account);
        UUID device = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            post("/api/auth/login", Map.of("email", account.email(), "password", "nope" + i, "deviceId", device.toString()), null);
        }
        assertEquals("ACCOUNT_LOCKED", post("/api/auth/login", Map.of("email", account.email(), "password", THIRD, "deviceId", device.toString()), null).code());
        String code = recoveryCode(token, account.email());
        assertEquals(204, post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", THIRD), null).status());
        assertEquals(200, post("/api/auth/login", Map.of("email", account.email(), "password", THIRD, "deviceId", device.toString()), null).status());
    }

    @Test
    void aWrongWeakOrShortAttemptLeavesTheTokenAndTheCodeUsable() throws Exception {
        Account account = newMember();
        String token = recoveryToken(account);
        String code = recoveryCode(token, account.email());
        String wrong = RegistrationTest.wrongCodeFor(code);

        Res bad = post("/api/recovery/complete", Map.of("token", token, "code", wrong, "newPassword", THIRD), null);
        assertEquals("CODE_INVALID", bad.code());
        assertEquals(4, bad.body().get("attemptsLeft").asInt());
        assertEquals("PASSWORD_TOO_WEAK", post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", "Password-Password-1"), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", "short"), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/recovery/complete", Map.of("token", token, "code", "12ab56", "newPassword", THIRD), null).code());
        assertEquals(204, post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", THIRD), null).status());
    }

    @Test
    void fiveWrongRecoveryCodesBurnTheCodeButNotTheLink() throws Exception {
        Account account = newMember();
        String token = recoveryToken(account);
        String code = recoveryCode(token, account.email());
        String wrong = RegistrationTest.wrongCodeFor(code);
        for (int i = 0; i < 5; i++) {
            assertEquals("CODE_INVALID", post("/api/recovery/complete", Map.of("token", token, "code", wrong, "newPassword", THIRD), null).code());
        }
        assertEquals("CODE_EXPIRED", post("/api/recovery/complete", Map.of("token", token, "code", code, "newPassword", THIRD), null).code());
        clock.advance(Duration.ofSeconds(61));
        String fresh = recoveryCode(token, account.email());
        assertEquals(204, post("/api/recovery/complete", Map.of("token", token, "code", fresh, "newPassword", THIRD), null).status());
    }

    @Test
    void anUnknownExpiredOrReplacedLinkIsRefused() throws Exception {
        assertEquals("RECOVERY_INVALID", post("/api/recovery/code", Map.of("token", "x".repeat(43)), null).code());
        assertEquals("RECOVERY_INVALID", post("/api/recovery/complete", Map.of("token", "x".repeat(43), "code", "123456", "newPassword", THIRD), null).code());
        assertEquals("VALIDATION_FAILED", post("/api/recovery/code", Map.of(), null).code());

        Account account = newMember();
        String first = recoveryToken(account);
        // a newer change would replace the link; here the 10-day rule is over, so change again
        clock.advance(Duration.ofDays(10).plusSeconds(1));
        Session phone = login(new Account(account.id(), account.email(), NEXT));
        assertEquals(204, changePassword(phone, new Account(account.id(), account.email(), NEXT), NEXT, THIRD).status());
        String second = mailer.lastRecoveryToken(account.email());
        assertFalse(first.equals(second));
        assertEquals("RECOVERY_INVALID", post("/api/recovery/code", Map.of("token", first), null).code(), "replaced by the newer link");
        assertEquals(202, post("/api/recovery/code", Map.of("token", second), null).status());

        clock.advance(Duration.ofDays(7).plusSeconds(1));
        assertEquals("RECOVERY_INVALID", post("/api/recovery/code", Map.of("token", second), null).code(), "seven days");
    }

    @Test
    void recoveryCodesAreThrottledAndAMailFailureStoresNothing() throws Exception {
        Account account = newMember();
        String token = recoveryToken(account);
        assertEquals(202, post("/api/recovery/code", Map.of("token", token), null).status());
        assertEquals(429, post("/api/recovery/code", Map.of("token", token), null).status());
        clock.advance(Duration.ofSeconds(61));
        mailer.fail = true;
        try {
            assertEquals("MAIL_UNAVAILABLE", post("/api/recovery/code", Map.of("token", token), null).code());
        } finally {
            mailer.fail = false;
        }
        assertEquals(202, post("/api/recovery/code", Map.of("token", token), null).status(), "a refused mail cost no throttle slot");
    }

    @Test
    void aRegistrationOrRecoveryCodeIsNotInterchangeableWithAPasswordChangeCode() throws Exception {
        Account account = newMember();
        Session phone = login(account);
        String recovery = codes.issue(EmailCodes.Purpose.RECOVERY, account.email());
        String register = codes.issue(EmailCodes.Purpose.REGISTER, account.email());
        String change = codes.issue(EmailCodes.Purpose.PASSWORD_CHANGE, account.email());
        org.junit.jupiter.api.Assumptions.assumeTrue(!change.equals(recovery) && !change.equals(register));
        assertEquals("CODE_INVALID", change(phone, account.password(), NEXT, recovery).code());
        assertEquals("CODE_INVALID", change(phone, account.password(), NEXT, register).code());
        assertNull(mailer.lastRecoveryToken(account.email()));
        assertEquals(204, change(phone, account.password(), NEXT, change).status());
    }
}
