package shelftap.desktop;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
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
 * the ATM-style waiting screen, {@code desk} starts at the librarian login (logging out goes to the kiosk), {@code gate} the book gate at the door.
 */
public class App extends Application implements AppContext.Navigator {
    /** First screen: the kiosk waiting screen or, for a desk-only machine, the librarian login. */
    public enum Mode {
        KIOSK, DESK, GATE;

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
                case "gate" -> GATE;
                default -> throw new IllegalArgumentException("shelftap.mode phải là kiosk, desk hoặc gate, không phải: " + value);
            };
        }
    }

    private static final double WIDTH = 1240;
    private static final double HEIGHT = 820;
    private static final double MIN_WIDTH = 900;
    private static final double MIN_HEIGHT = 640;

    private Stage stage;
    private AppContext ctx;
    private Mode mode = Mode.KIOSK;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        try {
            CardService card = CardServices.create();
            LibraryApi api = LibraryApis.create();
            ctx = new AppContext(card, api, LibraryApis.createMemberSession(api),
                    shelftap.desktop.tag.TagReaders.create());
            mode = Mode.fromSettings();
        } catch (RuntimeException e) {
            Ui.showError("Không khởi động được: " + Ui.message(e));
            Platform.exit();
            return;
        }
        ctx.setNavigator(this);
        stage.setTitle("ShelfTap – Thư viện thẻ thông minh");
        if (mode == Mode.GATE) {
            setRoot(Ui.load("gate.fxml", ctx), 1240, 820);
        } else if (mode == Mode.DESK) {
            showLogin();
        } else {
            showKioskHome();
        }
        stage.show();
    }

    @Override
    public void showLogin() {
        setRoot(Ui.load("login.fxml", ctx), 520, 420);
    }

    @Override
    public void showKioskHome() {
        setRoot(Ui.load("kiosk-home.fxml", ctx), 1240, 820);
    }

    @Override
    public void showKioskMember() {
        setRoot(Ui.load("kiosk-member.fxml", ctx), 1240, 820);
    }

    @Override
    public void showMain() {
        setRoot(Ui.load("main.fxml", ctx), 1240, 820);
    }

    /**
     * Shows a screen. The first one gets the full window size, shrunk to the display; later ones keep the size the window
     * has, so a maximized or resized window stays as the user left it.
     */
    private void setRoot(Parent root, double w, double h) {
        Scene current = stage.getScene();
        if (current != null) {
            w = current.getWidth();
            h = current.getHeight();
        } else {
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            // Full size even when the first screen is the small login form: later screens keep it.
            w = Math.min(WIDTH, screen.getWidth() * 0.95);
            h = Math.min(HEIGHT, screen.getHeight() * 0.92);
            stage.setMinWidth(Math.min(MIN_WIDTH, screen.getWidth()));
            stage.setMinHeight(Math.min(MIN_HEIGHT, screen.getHeight()));
        }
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
