package shelftap.desktop.ui.flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.StaffItem;
import shelftap.desktop.api.StaffMe;
import shelftap.desktop.ui.flow.StaffLogin.PasswordChange;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The forced password change gate of an account that was just created or reset (S3, no 2FA). */
class StaffLoginTest {
    private static final String TEMP = "temporary-password-1";
    private static final String OWN = "my-own-password-2026";

    private FakeLibraryApi api;

    @BeforeEach
    void setUp() {
        api = new FakeLibraryApi();
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.ADMIN_PASSWORD);
        StaffItem created = api.createStaff("new.librarian", "new.librarian@x.test", TEMP, FakeLibraryApi.ROLE_LIBRARIAN);
        assertTrue(created.active());
        api.logout();
    }

    @Test
    void aNewAccountCanCallNothingButItsOwnPasswordChangeUntilItChangesIt() {
        api.login("new.librarian", TEMP);

        assertTrue(api.staffMe().mustChangePassword());
        ApiException e = assertThrows(ApiException.class, () -> api.searchMembers("An"));
        assertEquals("PASSWORD_CHANGE_REQUIRED", e.code());
        assertEquals(403, e.status());

        api.changeOwnPassword(TEMP, OWN);

        assertFalse(api.staffMe().mustChangePassword());
        assertFalse(api.searchMembers("An").isEmpty());
    }

    @Test
    void loginAsksForTheChangeBeforeReturningAndTheMainWindowMayOpenAfterwards() {
        List<String> errors = new ArrayList<>();

        Optional<StaffMe> me = StaffLogin.run(api, "new.librarian", TEMP, err -> {
            errors.add(String.valueOf(err));
            return Optional.of(new PasswordChange(TEMP, OWN));
        });

        assertTrue(me.isPresent());
        assertFalse(me.get().mustChangePassword());
        assertEquals(List.of("null"), errors);
        assertTrue(api.currentStaff().isPresent());
        assertFalse(api.searchMembers("An").isEmpty(), "the calls work now");
        // the new password is the one that logs in
        api.logout();
        api.login("new.librarian", OWN);
        assertThrows(ApiException.class, () -> api.login("new.librarian", TEMP));
    }

    @Test
    void cancellingTheChangeLogsOutAndNeverOpensTheWindow() {
        Optional<StaffMe> me = StaffLogin.run(api, "new.librarian", TEMP, err -> Optional.empty());

        assertTrue(me.isEmpty());
        assertTrue(api.currentStaff().isEmpty());
    }

    @Test
    void aWrongCurrentPasswordIsAskedAgainWithTheMessage() {
        List<String> errors = new ArrayList<>();
        List<PasswordChange> answers = new ArrayList<>(List.of(new PasswordChange("not-the-password", OWN),
                new PasswordChange(TEMP, OWN)));

        Optional<StaffMe> me = StaffLogin.run(api, "new.librarian", TEMP, err -> {
            errors.add(err);
            return Optional.of(answers.remove(0));
        });

        assertTrue(me.isPresent());
        assertEquals(2, errors.size());
        assertEquals(null, errors.get(0));
        assertEquals(ApiException.messageFor("INVALID_CREDENTIALS"), errors.get(1));
    }

    @Test
    void anUnfixableFailureEndsTheLoginAndTheSession() {
        // validation by the fake: a too short new password is VALIDATION_FAILED (retryable), a lost session is not
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.ADMIN_PASSWORD);
        String id = api.staff().stream().filter(s -> s.username().equals("new.librarian")).findFirst().orElseThrow().staffId();
        api.resetStaffPassword(id, TEMP);
        api.logout();

        ApiException e = assertThrows(ApiException.class, () -> StaffLogin.run(api, "new.librarian", TEMP, err -> {
            api.logout(); // the session disappears while the dialog is open
            return Optional.of(new PasswordChange(TEMP, OWN));
        }));

        assertEquals(ApiException.NOT_LOGGED_IN, e.code());
        assertTrue(api.currentStaff().isEmpty());
    }

    @Test
    void anAdminsResetMakesTheAccountForceAChangeAgain() {
        api.login("new.librarian", TEMP);
        api.changeOwnPassword(TEMP, OWN);
        api.logout();
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.ADMIN_PASSWORD);
        String id = api.staff().stream().filter(s -> s.username().equals("new.librarian")).findFirst().orElseThrow().staffId();

        api.resetStaffPassword(id, "reset-by-admin-pass-1");
        api.logout();
        api.login("new.librarian", "reset-by-admin-pass-1");

        assertTrue(api.staffMe().mustChangePassword());
    }
}
