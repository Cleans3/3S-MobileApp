package shelftap.desktop.ui;

import javafx.beans.binding.Bindings;
import javafx.scene.control.Label;

/**
 * A wrapping status/message label that takes no space while its text is blank, so empty messages do not leave gaps in
 * a layout. Use it in FXML in place of {@code Label} for messages set with {@link Ui#status}.
 */
public class MessageLabel extends Label {
    public MessageLabel() {
        setWrapText(true);
        setMaxWidth(Double.MAX_VALUE);
        var shown = Bindings.createBooleanBinding(() -> getText() != null && !getText().isBlank(), textProperty());
        visibleProperty().bind(shown);
        managedProperty().bind(shown);
    }
}
