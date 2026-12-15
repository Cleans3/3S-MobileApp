package shelftap.desktop.api;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Asks the librarian for the password again when the server answers {@code 403 STEP_UP_REQUIRED} (API.md "Step-up").
 * Called on a worker thread and blocks until the person answers; an implementation shows its dialog on the UI thread.
 * Re-authentication is not 2FA: it is the same password, asked again, so a stolen token alone cannot do a dangerous act.
 */
@FunctionalInterface
public interface StepUpPrompt {
    /** Attempts at the password before the call fails: the server counts every wrong one toward the account lockout. */
    int MAX_ATTEMPTS = 3;

    /**
     * @param previousError the message of the last wrong password, or null on the first ask
     * @return the password, or empty when the person cancelled
     */
    Optional<String> password(String previousError);

    /**
     * Asks up to {@link #MAX_ATTEMPTS} times and hands each password to {@code reauth} ({@link LibraryApi#reauth}).
     *
     * @return true when a password was accepted; false when the person cancelled
     * @throws ApiException a failure other than a wrong password, or the last wrong password
     */
    static boolean ask(StepUpPrompt prompt, Consumer<String> reauth) {
        String error = null;
        ApiException last = null;
        for (int i = 0; i < MAX_ATTEMPTS; i++) {
            Optional<String> pw = prompt.password(error);
            if (pw.isEmpty()) {
                return false;
            }
            try {
                reauth.accept(pw.get());
                return true;
            } catch (ApiException e) {
                if (!"INVALID_CREDENTIALS".equals(e.code())) {
                    throw e;
                }
                last = e;
                error = e.getMessage();
            }
        }
        throw last;
    }
}
