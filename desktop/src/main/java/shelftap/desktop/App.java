package shelftap.desktop;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/** Placeholder window; the real librarian/kiosk UI replaces this. */
public class App extends Application {
    @Override
    public void start(Stage stage) {
        stage.setTitle("ShelfTap Desktop");
        stage.setScene(new Scene(new StackPane(new Label("ShelfTap Desktop")), 480, 320));
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
