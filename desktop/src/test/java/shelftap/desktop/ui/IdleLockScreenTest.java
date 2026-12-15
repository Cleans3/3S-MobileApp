package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.GraphicsEnvironment;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** The desk idle lock screen (S13): its two buttons sit centred under the password field, not flush left (F-56). */
class IdleLockScreenTest {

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
    void theButtonsAreCenteredUnderThePasswordField() throws Exception {
        CompletableFuture<VBox> built = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                built.complete(MainController.lockBox(new Label("t"), new Label("w"), new PasswordField(),
                        new Button("Mở khóa"), new Button("Đăng xuất"), new Label()));
            } catch (Throwable t) {
                built.completeExceptionally(t);
            }
        });
        VBox box = built.get(30, TimeUnit.SECONDS);
        assertEquals(Pos.CENTER, box.getAlignment());
        HBox row = box.getChildren().stream().filter(n -> n instanceof HBox).map(n -> (HBox) n).findFirst().orElseThrow();
        assertEquals(Pos.CENTER, row.getAlignment(), "the buttons were flush left");
        assertEquals(List.of("Mở khóa", "Đăng xuất"), row.getChildren().stream().map(n -> ((Button) n).getText()).toList());
    }
}
