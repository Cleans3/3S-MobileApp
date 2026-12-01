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
 * ShelfTap desktop: librarian desk and member kiosk in one window. The card service and the server client are
 * created once here and shared (jCardSim allows only one simulated card per process). Pick them with
 * {@code SHELFTAP_CARD=sim|pcsc|fake} and {@code SHELFTAP_API=http|fake} (or the {@code shelftap.*} system properties).
 */
public class App extends Application implements AppContext.Navigator {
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
        } catch (RuntimeException e) {
            Ui.showError("Không khởi động được: " + Ui.message(e));
            Platform.exit();
            return;
        }
        ctx.setNavigator(this);
        stage.setTitle("ShelfTap – Thư viện thẻ thông minh");
        stage.setMinWidth(900);
        stage.setMinHeight(640);
        showLogin();
        stage.show();
    }

    @Override
    public void showLogin() {
        setRoot(Ui.load("login.fxml", ctx), 520, 420);
    }

    @Override
    public void showMain() {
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
