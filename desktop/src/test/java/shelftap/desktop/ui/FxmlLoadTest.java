package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.scene.Parent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.card.FakeCardService;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Loads every screen's FXML with its controller (fake backends). Skipped where there is no display. */
class FxmlLoadTest {

    @BeforeAll
    static void startFx() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "no display");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyRunning) {
            started.complete(null);
        }
        started.get(20, TimeUnit.SECONDS);
    }

    @Test
    void loginAndMainWindowLoad() throws Exception {
        FakeLibraryApi api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        AppContext ctx = new AppContext(new FakeCardService(), api);
        CompletableFuture<Parent[]> loaded = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                loaded.complete(new Parent[] {Ui.load("login.fxml", ctx), Ui.load("main.fxml", ctx)});
            } catch (Throwable t) {
                loaded.completeExceptionally(t);
            }
        });
        Parent[] roots = loaded.get(30, TimeUnit.SECONDS);
        assertNotNull(roots[0]);
        assertNotNull(roots[1]);
        ctx.shutdown();
    }

    @Test
    void kioskScreensLoad() throws Exception {
        FakeLibraryApi api = new FakeLibraryApi();
        AppContext ctx = new AppContext(new FakeCardService(), api);
        CompletableFuture<Parent[]> loaded = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                loaded.complete(new Parent[] {Ui.load("kiosk-home.fxml", ctx), Ui.load("kiosk-member.fxml", ctx),
                        Ui.load("simbar.fxml", ctx), Ui.load("wallet-pane.fxml", ctx), Ui.load("kiosk-change-pin.fxml", ctx),
                        Ui.load("gate.fxml", ctx)});
            } catch (Throwable t) {
                loaded.completeExceptionally(t);
            }
        });
        for (Parent root : loaded.get(30, TimeUnit.SECONDS)) {
            assertNotNull(root);
        }
        ctx.shutdown();
    }
}
