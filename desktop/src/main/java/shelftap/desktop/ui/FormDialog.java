package shelftap.desktop.ui;

import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/** A modal OK/Cancel form: label + field rows, and OK stays disabled-by-refusal while the checker reports problems. */
final class FormDialog<T> {
    private final Dialog<T> dialog = new Dialog<>();
    private final GridPane grid = new GridPane();
    private final Label problems = new Label();
    private int row;

    FormDialog(String title) {
        dialog.setTitle(title);
        dialog.setHeaderText(null);
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(12));
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(130);
        ColumnConstraints fields = new ColumnConstraints();
        fields.setMinWidth(300);
        fields.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(labels, fields);
        problems.getStyleClass().add("msg-error");
        problems.setWrapText(true);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    }

    <N extends Node> N row(String label, N field) {
        grid.add(new Label(label), 0, row);
        grid.add(field, 1, row);
        row++;
        return field;
    }

    /** A line of explanation across both columns, in the hint style. */
    void note(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("hint");
        label.setWrapText(true);
        grid.add(label, 0, row++, 2, 1);
    }

    /** Puts a problem above the form before it is shown, e.g. why the last attempt was refused. */
    void problem(String text) {
        problems.setText(text == null ? "" : text);
    }

    /** Shows the form; OK is refused (and the problems listed) until {@code check} of {@code build} is empty. */
    Optional<T> show(Supplier<T> build, Function<T, List<String>> check) {
        dialog.getDialogPane().setContent(new VBox(6, grid, problems));
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, ev -> {
            List<String> found = check.apply(build.get());
            if (!found.isEmpty()) {
                problems.setText(String.join("\n", found));
                ev.consume();
            }
        });
        dialog.setResultConverter(b -> b == ButtonType.OK ? build.get() : null);
        return dialog.showAndWait();
    }
}
