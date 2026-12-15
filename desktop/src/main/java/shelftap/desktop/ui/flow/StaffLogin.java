package shelftap.desktop.ui.flow;

import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.StaffMe;

import java.util.Optional;
import java.util.Set;

/**
 * Staff login with the forced password change in front of the main window: an account that was just created or reset
 * ({@link StaffMe#mustChangePassword()}) can call nothing but its own password change until that is done, so the window
 * is only shown after {@link #run} returns a {@link StaffMe} that no longer needs it.
 */
public final class StaffLogin {
    /** What the person typed in the change dialog; never printed. */
    public record PasswordChange(String current, String next) {
        @Override
        public String toString() {
            return "PasswordChange[***]";
        }
    }

    /** Asks for the change; runs on the worker thread and blocks (the UI shows a dialog). Empty = cancelled. */
    @FunctionalInterface
    public interface ChangePrompt {
        /** @param previousError the message of the last refused change, or null on the first ask */
        Optional<PasswordChange> ask(String previousError);
    }

    /** Refusals the person can fix by typing again; anything else ends the login. */
    private static final Set<String> RETRYABLE = Set.of("INVALID_CREDENTIALS", "PASSWORD_TOO_WEAK", "VALIDATION_FAILED");

    private StaffLogin() {
    }

    /**
     * Logs in and, while the server says the password must change, asks and changes it.
     *
     * @return the account as the server now describes it; empty when the change was cancelled, after logging out again
     * @throws ApiException the login failed, or the change failed for a reason the person cannot fix by retyping
     */
    public static Optional<StaffMe> run(LibraryApi api, String username, String password, ChangePrompt prompt) {
        api.login(username, password);
        try {
            StaffMe me = api.staffMe();
            String error = null;
            while (me.mustChangePassword()) {
                Optional<PasswordChange> change = prompt.ask(error);
                if (change.isEmpty()) {
                    api.logout();
                    return Optional.empty();
                }
                try {
                    api.changeOwnPassword(change.get().current(), change.get().next());
                    error = null;
                    me = api.staffMe();
                } catch (ApiException e) {
                    if (!RETRYABLE.contains(e.code())) {
                        throw e;
                    }
                    error = e.getMessage();
                }
            }
            return Optional.of(me);
        } catch (RuntimeException e) {
            api.logout();
            throw e;
        }
    }
}
