package shelftap.desktop.ui;

import javafx.application.Platform;
import shelftap.desktop.api.StepUpPrompt;
import shelftap.desktop.ui.flow.StaffLogin;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/** The prompts the API and the login flow need while a worker thread waits: each shows its dialog on the FX thread. */
final class FxPrompts {
    private FxPrompts() {
    }

    /** {@link StepUpPrompt}: the "enter your password again" dialog. */
    static StepUpPrompt stepUp() {
        return error -> onFx(() -> Dialogs.passwordAgain(error));
    }

    /** {@link StaffLogin.ChangePrompt}: the forced password change dialog (cancel = log out). */
    static StaffLogin.ChangePrompt forcedChange() {
        return error -> onFx(() -> Dialogs.changePassword(true, error));
    }

    /** Runs {@code dialog} on the FX thread and waits for the answer; an interrupted wait counts as cancelled. */
    static <T> Optional<T> onFx(Supplier<Optional<T>> dialog) {
        if (Platform.isFxApplicationThread()) {
            return dialog.get();
        }
        CompletableFuture<Optional<T>> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                answer.complete(dialog.get());
            } catch (RuntimeException e) {
                answer.completeExceptionally(e);
            }
        });
        try {
            return answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}
