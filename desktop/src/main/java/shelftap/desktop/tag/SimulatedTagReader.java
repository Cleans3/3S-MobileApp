package shelftap.desktop.tag;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

/**
 * Simulated book-tag reader: shows a JavaFX list of the sample book codes (loaded from the desktop's
 * own {@code sample-tags.txt} resource, never from the database). Tags are validated
 * against {@code ^[0-9A-F]{16}$}.
 *
 * <p>Safe to call from a background worker thread: marshals the dialog onto the JavaFX Application Thread automatically.
 */
public final class SimulatedTagReader implements TagReader {
    public static final Pattern TAG_PATTERN = Pattern.compile("^[0-9A-F]{16}$");
    private static final String RESOURCE = "/shelftap/desktop/tag/sample-tags.txt";

    public record SampleTag(String tagId, String barcode, String title, String status) {
        @Override
        public String toString() {
            return barcode + " · " + title
                    + ("WITHDRAWN".equals(status) ? " [không cho mượn]" : "");
        }
    }

    private final List<SampleTag> samples;
    private java.util.function.Supplier<List<SampleTag>> shelf;

    public SimulatedTagReader() {
        this(loadSampleTags());
    }

    SimulatedTagReader(List<SampleTag> samples) {
        this.samples = List.copyOf(samples);
    }

    /** Where the current list of books comes from; the built-in samples are used when it has none or fails. */
    public void setSource(java.util.function.Supplier<List<SampleTag>> source) {
        this.shelf = source;
    }

    private List<SampleTag> books() {
        if (shelf != null) {
            try {
                List<SampleTag> now = shelf.get();
                if (!now.isEmpty()) {
                    return now;
                }
            } catch (RuntimeException e) {
                // no list from the server: fall back to the samples
            }
        }
        return samples;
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

    /** Stands in for the barcode scanner: pick the book's code from the list (type to narrow it, double click picks). */
    private String showDialog() {
        Dialog<String> dialog = new Dialog<>();
        dialog.setTitle("Quét mã sách (giả lập)");
        dialog.setHeaderText("Chọn mã cuốn sách đang cầm");

        ButtonType okType = new ButtonType("Chọn", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelType = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(okType, cancelType);

        TextField filter = new TextField();
        filter.setPromptText("Gõ mã sách hoặc tên sách, ví dụ SHELF-0012");
        FilteredList<SampleTag> shown = new FilteredList<>(FXCollections.observableArrayList(books()));
        ListView<SampleTag> list = new ListView<>(shown);
        list.setPrefSize(460, 320);
        list.setPlaceholder(new Label("Không có sách nào khớp."));
        list.getSelectionModel().selectFirst();
        filter.textProperty().addListener((obs, old, text) -> {
            String q = text.strip().toLowerCase(Locale.ROOT);
            shown.setPredicate(t -> t.toString().toLowerCase(Locale.ROOT).contains(q));
            list.getSelectionModel().selectFirst();
        });

        Button okBtn = (Button) dialog.getDialogPane().lookupButton(okType);
        okBtn.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && list.getSelectionModel().getSelectedItem() != null) {
                okBtn.fire();
            }
        });

        VBox content = new VBox(8, filter, list);
        content.setPadding(new Insets(12));
        dialog.getDialogPane().setContent(content);
        dialog.setResultConverter(btn -> btn == okType && list.getSelectionModel().getSelectedItem() != null
                ? list.getSelectionModel().getSelectedItem().tagId() : null);

        Platform.runLater(filter::requestFocus);
        return dialog.showAndWait().orElse(null);
    }
}
