package shelftap.desktop.tag;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

/**
 * Simulated book-tag reader: shows a JavaFX dialog with a {@link ComboBox} of sample tags (loaded from the desktop's
 * own {@code sample-tags.txt} resource, never from the database) and a manual {@link TextField}. Validates strictly
 * against {@code ^([0-9A-F]{14}|[0-9A-F]{16})$}.
 *
 * <p>Safe to call from a background worker thread: marshals the dialog onto the JavaFX Application Thread automatically.
 */
public final class SimulatedTagReader implements TagReader {
    public static final Pattern TAG_PATTERN = Pattern.compile("^([0-9A-F]{14}|[0-9A-F]{16})$");
    private static final String RESOURCE = "/shelftap/desktop/tag/sample-tags.txt";

    public record SampleTag(String tagId, String barcode, String title, String status) {
        @Override
        public String toString() {
            return barcode + " · " + title + " (" + tagId + ")"
                    + ("WITHDRAWN".equals(status) ? " [không cho mượn]" : "");
        }
    }

    private final List<SampleTag> samples;

    public SimulatedTagReader() {
        this(loadSampleTags());
    }

    SimulatedTagReader(List<SampleTag> samples) {
        this.samples = List.copyOf(samples);
    }

    public static boolean isValidTagId(String value) {
        return value != null && TAG_PATTERN.matcher(value).matches();
    }

    public static List<SampleTag> loadSampleTags() {
        try (InputStream in = SimulatedTagReader.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Không tìm thấy tài nguyên " + RESOURCE);
            }
            List<SampleTag> out = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String s = line.strip();
                    if (s.isEmpty() || s.startsWith("#")) {
                        continue;
                    }
                    String[] parts = s.split("\\|", -1);
                    if (parts.length >= 4 && isValidTagId(parts[0].strip())) {
                        out.add(new SampleTag(parts[0].strip(), parts[1].strip(), parts[2].strip(), parts[3].strip()));
                    }
                }
            }
            return List.copyOf(out);
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được danh sách tag mẫu: " + e.getMessage(), e);
        }
    }

    @Override
    public String readTagId() {
        if (Platform.isFxApplicationThread()) {
            return showDialog();
        }
        CompletableFuture<String> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                future.complete(showDialog());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException("Không mở được hộp thoại quét tag sách.", cause);
        }
    }

    private String showDialog() {
        Dialog<String> dialog = new Dialog<>();
        dialog.setTitle("Quét tag sách (giả lập)");
        dialog.setHeaderText("Chọn sách mẫu hoặc nhập tay mã tag (14 hoặc 16 ký tự hex in hoa)");

        ButtonType okType = new ButtonType("Xác nhận", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelType = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(okType, cancelType);

        ComboBox<SampleTag> combo = new ComboBox<>(FXCollections.observableArrayList(samples));
        combo.setPromptText("Chọn bản sách mẫu...");
        combo.setPrefWidth(460);

        TextField manualField = new TextField();
        manualField.setPromptText("VD: 00000000000104E0 (14 hoặc 16 ký tự 0-9, A-F)");

        Label errorLabel = new Label();
        errorLabel.setStyle("-fx-text-fill: #b3261e; -fx-font-weight: bold;");

        combo.valueProperty().addListener((obs, old, picked) -> {
            if (picked != null) {
                manualField.setText(picked.tagId());
                errorLabel.setText("");
            }
        });

        VBox content = new VBox(8,
                new Label("Danh sách tag mẫu:"),
                combo,
                new Label("Mã tag (gõ tay hoặc tự điền từ danh sách):"),
                manualField,
                errorLabel);
        content.setPadding(new Insets(12));
        dialog.getDialogPane().setContent(content);

        Button okBtn = (Button) dialog.getDialogPane().lookupButton(okType);
        okBtn.addEventFilter(ActionEvent.ACTION, event -> {
            String raw = manualField.getText() == null ? "" : manualField.getText().strip();
            if (!isValidTagId(raw)) {
                errorLabel.setText("Mã tag phải gồm đúng 14 hoặc 16 ký tự hex in hoa (0-9, A-F), ví dụ 00000000000104E0.");
                event.consume();
            }
        });

        dialog.setResultConverter(btn -> btn == okType
                ? (manualField.getText() == null ? null : manualField.getText().strip())
                : null);

        Platform.runLater(manualField::requestFocus);
        return dialog.showAndWait().orElse(null);
    }
}
