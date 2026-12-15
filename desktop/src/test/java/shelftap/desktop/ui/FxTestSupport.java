package shelftap.desktop.ui;

import javafx.application.Platform;
import org.junit.jupiter.api.Assumptions;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Starts the JavaFX toolkit for the UI tests. Without a display they are skipped on a developer machine; on CI (the
 * {@code CI} environment variable GitHub Actions sets) a missing display is a failure instead, so that the build cannot
 * go green while quietly running none of them. CI gives the display with {@code xvfb-run}.
 */
final class FxTestSupport {
    private FxTestSupport() {
    }

    /** Starts the toolkit once per JVM and keeps it alive when a test closes the last window (implicit exit would end it for every later test). */
    static void start() throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            if (System.getenv("CI") != null) {
                throw new AssertionError("no display on CI: run the desktop tests under xvfb-run, or the UI tests do not run");
            }
            Assumptions.abort("no display");
        }
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyRunning) {
            started.complete(null);
        }
        started.get(20, TimeUnit.SECONDS);
        Platform.setImplicitExit(false);
    }
}
