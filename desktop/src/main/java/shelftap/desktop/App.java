package shelftap.desktop;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.LibraryApis;
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.CardServices;
import shelftap.desktop.ui.AppContext;
import shelftap.desktop.ui.Ui;

/**
 * ShelfTap desktop: member kiosk and librarian desk in one window. The card service and the server client are
 * created once here and shared (jCardSim allows only one simulated card per process). Pick them with
 * {@code SHELFTAP_CARD=sim|pcsc|fake} and {@code SHELFTAP_API=http|fake} (or the {@code shelftap.*} system properties).
 * {@code SHELFTAP_MODE=kiosk|desk} (property {@code shelftap.mode}) picks the first screen: {@code kiosk} (default) is
 * the ATM-style waiting screen, {@code desk} the librarian login as before. With a simulated card the "Giả lập" bar also
 * moves between the two ({@link AppContext#switchStation()}); a real reader never shows that.
 */
public class App extends Application implements AppContext.Navigator {
    /** First screen: the kiosk waiting screen or, for a desk-only machine, the librarian login. */
    public enum Mode {
        KIOSK, DESK;

        /** {@code shelftap.mode} / {@code SHELFTAP_MODE}: kiosk (default) or desk. */
        public static Mode fromSettings() {
            String v = System.getProperty("shelftap.mode");
            if (v == null || v.isBlank()) {
                v = System.getenv("SHELFTAP_MODE");
            }
            return parse(v);
        }

        public static Mode parse(String value) {
            if (value == null || value.isBlank()) {
                return KIOSK;
            }
            return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "kiosk" -> KIOSK;
                case "desk" -> DESK;
                default -> throw new IllegalArgumentException("shelftap.mode phải là kiosk hoặc desk, không phải: " + value);
            };
        }
    }

    private Stage stage;
    private AppContext ctx;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        try {
            CardService card = CardServices.create();
            LibraryApi api = LibraryApis.create();
            ctx = new AppContext(card, api, LibraryApis.createMemberSession(api),
                    shelftap.desktop.tag.TagReaders.create());
            // A staff call the server wants a fresh password for (403 STEP_UP_REQUIRED) asks through this dialog.
            api.setStepUpPrompt(Ui.stepUpPrompt());
            shelftap.desktop.util.IdleLock.configured(); // a bad idle setting stops the start-up, not the first lock
            ctx.setDeskMode(Mode.fromSettings() == Mode.DESK);
        } catch (RuntimeException e) {
            Ui.showError("Không khởi động được: " + Ui.message(e));
            Platform.exit();
            return;
        }
        ctx.setNavigator(this);
        stage.setTitle("ShelfTap – Thư viện thẻ thông minh");
        stage.setMinWidth(900);
        stage.setMinHeight(640);
        ctx.kioskScreen().set(!ctx.deskMode());
        if (ctx.deskMode()) {
            showLogin();
        } else {
            showKioskHome();
        }
        stage.show();
    }

    @Override
    public void showLogin() {
        ctx.kioskScreen().set(false);
        setRoot(Ui.load("login.fxml", ctx), 520, 420);
    }

    @Override
    public void showKioskHome() {
        ctx.kioskScreen().set(true);
        setRoot(Ui.load("kiosk-home.fxml", ctx), 1240, 820);
        stage.centerOnScreen();
    }

    @Override
    public void showKioskMember() {
        ctx.kioskScreen().set(true);
        setRoot(Ui.load("kiosk-member.fxml", ctx), 1240, 820);
        stage.centerOnScreen();
    }

    @Override
    public void showMain() {
        ctx.kioskScreen().set(false);
        setRoot(Ui.load("main.fxml", ctx), 1240, 820);
        stage.centerOnScreen();
    }

    private void setRoot(Parent root, double w, double h) {
        Scene scene = new Scene(root, w, h);
        scene.getStylesheets().add(Ui.class.getResource("app.css").toExternalForm());
        stage.setScene(scene);
    }

    @Override
    public void stop() {
        if (ctx != null) {
            try {
                ctx.memberSession().logout();
            } catch (RuntimeException ignored) {
                // closing anyway
            }
            try {
                ctx.api().logout();
            } catch (RuntimeException ignored) {
                // closing anyway
            }
            ctx.shutdown();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
