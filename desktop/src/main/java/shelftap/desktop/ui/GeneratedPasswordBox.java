package shelftap.desktop.ui;

import javafx.scene.control.Button;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import shelftap.desktop.ui.flow.PasswordGenerator;

/**
 * The initial-password input of the account forms: a random password, shown so it can be copied, with "Sao chép",
 * "Tạo lại" (new random one) and "Tự nhập" (clears the field for a password typed by hand).
 */
final class GeneratedPasswordBox extends HBox {
    private final TextField generated = new TextField();
    private final PasswordField manual = new PasswordField();
    private final Button copy = new Button("Sao chép");
    private final Button regenerate = new Button("Tạo lại");
    private final Button typeIt = new Button("Tự nhập");
    private boolean manualMode;

    GeneratedPasswordBox() {
        super(6);
        generated.setEditable(false);
        generated.getStyleClass().add("mono");
        manual.setPromptText("Nhập mật khẩu");
        HBox.setHgrow(generated, Priority.ALWAYS);
        HBox.setHgrow(manual, Priority.ALWAYS);
        copy.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(password());
            Clipboard.getSystemClipboard().setContent(content);
        });
        regenerate.setOnAction(e -> reset());
        typeIt.setOnAction(e -> {
            manualMode = true;
            manual.clear();
            show();
            manual.requestFocus();
        });
        reset();
    }

    /** A new random password, and back to generated mode. */
    void reset() {
        manualMode = false;
        generated.setText(PasswordGenerator.generate());
        show();
    }

    String password() {
        return manualMode ? manual.getText() : generated.getText();
    }

    boolean isManual() {
        return manualMode;
    }

    private void show() {
        getChildren().setAll(manualMode ? manual : generated);
        if (!manualMode) {
            getChildren().addAll(copy, regenerate, typeIt);
        } else {
            getChildren().add(regenerate);
        }
    }
}
