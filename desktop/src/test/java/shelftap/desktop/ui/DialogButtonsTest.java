package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.card.FakeCardService;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every desktop dialog button is Vietnamese (JavaFX's own are English), from the one set in {@link Ui}. */
class DialogButtonsTest {

    @BeforeAll
    static void startFx() throws Exception {
        FxTestSupport.start();
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                f.complete(work.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(30, TimeUnit.SECONDS);
    }

    @Test
    void theSharedButtonsAreVietnameseAndKeepTheirRoles() {
        assertEquals("Đồng ý", Ui.OK.getText());
        assertEquals("Hủy", Ui.CANCEL.getText());
        assertEquals("Đóng", Ui.CLOSE.getText());
        assertEquals(ButtonBar.ButtonData.OK_DONE, Ui.OK.getButtonData());
        assertTrue(Ui.CANCEL.getButtonData().isCancelButton() && Ui.CLOSE.getButtonData().isCancelButton());
    }

    @Test
    void aConfirmationAlertBuiltWithThemShowsHủyAndĐồngÝ() throws Exception {
        List<String> labels = onFx(() -> {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION, "x", Ui.OK, Ui.CANCEL);
            DialogPane pane = a.getDialogPane();
            return pane.getButtonTypes().stream().map(ButtonType::getText).toList();
        });
        assertEquals(List.of("Đồng ý", "Hủy"), labels);
    }

    @Test
    void theTopupAmountStepHasItsOwnCancel() throws Exception {
        FakeLibraryApi api = new FakeLibraryApi();
        AppContext ctx = new AppContext(new FakeCardService(), api);
        Stage[] shown = new Stage[1];
        Stage[] ownerRef = new Stage[1];
        onFx(() -> {
            Stage owner = new Stage();
            ownerRef[0] = owner;
            owner.setScene(new Scene(new javafx.scene.layout.StackPane()));
            owner.show();
            TopupDialog.open(ctx, owner, t -> { }, () -> { });
            shown[0] = Stage.getWindows().stream().filter(w -> w != owner && w.isShowing()).map(w -> (Stage) w).findFirst().orElseThrow();
            return null;
        });
        Parent root = onFx(() -> shown[0].getScene().getRoot());
        Button cancel = onFx(() -> root.lookupAll(".button").stream().filter(n -> n instanceof Button b && "Hủy".equals(b.getText()))
                .map(n -> (Button) n).findFirst().orElseThrow());
        onFx(() -> {
            cancel.fire();
            return null;
        });
        assertEquals(false, onFx(shown[0]::isShowing));
        onFx(() -> {
            ownerRef[0].close(); // other UI tests look for "the one open window"
            return null;
        });
        ctx.shutdown();
    }
}
