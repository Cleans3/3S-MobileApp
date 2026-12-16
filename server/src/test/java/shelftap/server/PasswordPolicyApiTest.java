package shelftap.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Changing the password through the API (API.md: 8 to 128 characters, blocklist, reasons). */
class PasswordPolicyApiTest extends IntegrationTest {
    Res change(Session who, Account account, String next) throws Exception {
        return post("/api/me/password", Map.of("currentPassword", account.password(), "newPassword", next), who.access());
    }

    @Test
    void sevenCharactersAreTooShortAndEightAreEnough() throws Exception {
        Account account = newMember();
        Session session = login(account);
        Res tooShort = change(session, account, "plumbu7"); // 7
        assertEquals(400, tooShort.status());
        assertEquals("VALIDATION_FAILED", tooShort.code());
        assertEquals(204, change(session, account, "plumbus7").status()); // 8
    }

    @Test
    void aWeakPasswordIsRefusedWithItsReason() throws Exception {
        Account account = newMember();
        Session session = login(account);

        Res common = change(session, account, "Password-Password-1");
        assertEquals(400, common.status());
        assertEquals("PASSWORD_TOO_WEAK", common.code());
        assertTrue(common.body().get("detail").asString().contains("common"), "the reason is given");

        assertEquals("PASSWORD_TOO_WEAK", change(session, account, "aaaaaaaaaaaaaaaaaaaa").code());
        assertEquals("PASSWORD_TOO_WEAK", change(session, account, "shelftap is a good library").code());
        String emailName = account.email().split("@")[0];
        assertEquals("PASSWORD_TOO_WEAK", change(session, account, "my login is " + emailName + " today").code());

        // nothing changed: the old password still logs in
        assertEquals(200, post("/api/auth/login", Map.of("email", account.email(), "password", account.password(),
                "deviceId", java.util.UUID.randomUUID().toString()), null).status());
    }

    /** B6 (audit S14): the password staff set when they register a member goes through the same policy, min 8. */
    @Test
    void theInitialPasswordOfARegisteredMemberFollowsThePolicyToo() throws Exception {
        Session staff = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN));
        String email = "reg-" + randomHex(5).toLowerCase() + "@test.example";
        java.util.function.Function<String, Res> register = password -> {
            try {
                return post("/api/members", Map.ofEntries(Map.entry("fullName", "Nguyen Registered"), Map.entry("email", email),
                        Map.entry("dateOfBirth", "2004-05-17"), Map.entry("cccd", String.valueOf(300_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L))),
                        Map.entry("phone", "0912345678"), Map.entry("memberType", "STUDENT"), Map.entry("initialPassword", password)), staff.access());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        assertEquals("VALIDATION_FAILED", register.apply("sevenpw").code(), "seven is too short");
        Res common = register.apply("Password-Password-1");
        assertEquals("PASSWORD_TOO_WEAK", common.code());
        assertTrue(common.body().get("detail").asString().contains("initialPassword"));
        assertEquals("PASSWORD_TOO_WEAK", register.apply("aaaaaaaaaaaaaaaaaaaa").code());
        assertEquals("PASSWORD_TOO_WEAK", register.apply("a nice walk with " + email.split("@")[0]).code(), "the email name is a context word");
        assertEquals(201, register.apply("an unremarkable sentence 42").status());
    }

    /** Eight raw characters are enough for the request, but the policy counts letters and digits: the reason says so. */
    @Test
    void eightCharactersOfMostlyPunctuationAreRefusedWithTheReason() throws Exception {
        Account account = newMember();
        Session session = login(account);
        Res res = change(session, account, "ab-cd-ef");
        assertEquals(400, res.status());
        assertEquals("PASSWORD_TOO_WEAK", res.code());
        assertTrue(res.body().get("detail").asString().contains("too short"), "the reason is given");
    }

    @Test
    void thePasswordIsStillCheckedForTheCurrentOneFirst() throws Exception {
        Account account = newMember();
        Session session = login(account);
        Res wrong = post("/api/me/password", Map.of("currentPassword", "not my password at all", "newPassword", "Password-Password-1"), session.access());
        assertEquals("INVALID_CREDENTIALS", wrong.code(), "a wrong current password is answered before the strength of the new one");
    }
}
