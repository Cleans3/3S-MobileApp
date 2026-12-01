package shelftap.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Changing the password through the API (API.md: 15 to 128 characters, blocklist, reasons). */
class PasswordPolicyApiTest extends IntegrationTest {
    Res change(Session who, Account account, String next) throws Exception {
        return post("/api/me/password", Map.of("currentPassword", account.password(), "newPassword", next), who.access());
    }

    @Test
    void fourteenCharactersAreTooShortAndFifteenAreEnough() throws Exception {
        Account account = newMember();
        Session session = login(account);
        Res tooShort = change(session, account, "a long enough!"); // 14
        assertEquals(400, tooShort.status());
        assertEquals("VALIDATION_FAILED", tooShort.code());
        assertEquals(204, change(session, account, "a long enough!!").status()); // 15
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

    @Test
    void thePasswordIsStillCheckedForTheCurrentOneFirst() throws Exception {
        Account account = newMember();
        Session session = login(account);
        Res wrong = post("/api/me/password", Map.of("currentPassword", "not my password at all", "newPassword", "Password-Password-1"), session.access());
        assertEquals("INVALID_CREDENTIALS", wrong.code(), "a wrong current password is answered before the strength of the new one");
    }
}
