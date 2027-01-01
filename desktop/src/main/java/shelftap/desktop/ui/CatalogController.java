package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import shelftap.desktop.api.ManagementApi.CatalogCopy;
import shelftap.desktop.api.ManagementApi.CatalogTitle;
import shelftap.desktop.api.ManagementApi.TitleDraft;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import java.util.function.Function;

/** Titles and copies (staff). */
public class CatalogController {
    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Label message;
    @FXML private TableView<CatalogTitle> titleTable;
    @FXML private TableColumn<CatalogTitle, String> titleCol;
    @FXML private TableColumn<CatalogTitle, String> isbnCol;
    @FXML private TableColumn<CatalogTitle, String> depositCol;
    @FXML private TableColumn<CatalogTitle, String> countCol;
    @FXML private TableView<CatalogCopy> copyTable;
    @FXML private TableColumn<CatalogCopy, String> barcodeCol;
    @FXML private TableColumn<CatalogCopy, String> shelfCol;
    @FXML private TableColumn<CatalogCopy, String> statusCol;
    @FXML private TableColumn<CatalogCopy, String> tagCol;
    @FXML private TextField search;
    @FXML private Label formCaption;
    @FXML private TextField titleField;
    @FXML private TextField isbnField;
    @FXML private TextField authorsField;
    @FXML private TextField subjectsField;
    @FXML private TextField depositField;
    @FXML private TextField priceField;
    @FXML private TextField barcodeField;
    @FXML private TextField shelfField;
    @FXML private ComboBox<String> statusBox;
    @FXML private Button saveButton;
    @FXML private Button addCopyButton;
    @FXML private Button statusButton;

    public CatalogController(AppContext ctx) {
        this.ctx = ctx;
    }

    private static final Map<String, String> STATUS = Map.of("LENDABLE", "Cho mượn", "WITHDRAWN", "Thanh lý", "LOST", "Mất");

    @FXML
    private void initialize() {
        col(titleCol, CatalogTitle::title);
        col(isbnCol, CatalogTitle::isbn);
        col(depositCol, t -> Ui.vnd(t.depositVnd()));
        col(countCol, t -> t.copiesAvailable() + " / " + t.copiesTotal());
        col(barcodeCol, CatalogCopy::barcode);
        col(shelfCol, c -> c.shelf() == null ? "" : c.shelf());
        col(statusCol, c -> STATUS.getOrDefault(c.status(), c.status()) + (c.onLoan() ? " (đang mượn)" : ""));
        col(tagCol, CatalogCopy::tagId);
        statusBox.getItems().setAll("Cho mượn", "Thanh lý", "Mất");
        saveButton.disableProperty().bind(ctx.busy());
        var noTitle = ctx.busy().or(titleTable.getSelectionModel().selectedItemProperty().isNull());
        addCopyButton.disableProperty().bind(noTitle);
        statusButton.disableProperty().bind(ctx.busy().or(copyTable.getSelectionModel().selectedItemProperty().isNull())
                .or(statusBox.valueProperty().isNull()));
        titleTable.getSelectionModel().selectedItemProperty().addListener((obs, old, t) -> show(t));
        onShow(() -> load(null));
    }

    private void load(String selectId) {
        String q = search.getText() == null ? "" : search.getText();
        call(() -> ctx.api().catalogTitles(q), list -> {
            titleTable.getItems().setAll(list);
            list.stream().filter(t -> t.titleId().equals(selectId)).findFirst()
                    .ifPresent(t -> titleTable.getSelectionModel().select(t));
        });
    }

    private void show(CatalogTitle t) {
        formCaption.setText(t == null ? "Đầu sách mới" : "Sửa đầu sách");
        titleField.setText(t == null ? "" : t.title());
        isbnField.setText(t == null ? "" : t.isbn());
        authorsField.setText(t == null ? "" : String.join("; ", t.authors()));
        subjectsField.setText(t == null ? "" : String.join("; ", t.subjects()));
        depositField.setText(t == null ? "50000" : String.valueOf(t.depositVnd()));
        priceField.setText(t == null ? "150000" : String.valueOf(t.priceVnd()));
        copyTable.getItems().clear();
        if (t != null) {
            loadCopies(t.titleId());
        }
    }

    private void loadCopies(String titleId) {
        call(() -> ctx.api().copies(titleId), copyTable.getItems()::setAll);
    }

    @FXML
    private void onSearch() {
        load(null);
    }

    @FXML
    private void onNew() {
        titleTable.getSelectionModel().clearSelection();
        show(null);
        titleField.requestFocus();
    }

    private static List<String> split(String text) {
        return Arrays.stream(text.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    @FXML
    private void onSave() {
        Long deposit = Ui.parseVnd(depositField.getText());
        Long price = Ui.parseVnd(priceField.getText());
        if (titleField.getText().isBlank() || split(authorsField.getText()).isEmpty() || deposit == null || price == null
                || !isbnField.getText().strip().matches("[0-9Xx-]{10,17}")) {
            Ui.status(message, "Cần tên sách, ISBN (10–17 ký tự số hoặc gạch nối), tác giả, tiền cọc và giá.", false);
            return;
        }
        TitleDraft draft = new TitleDraft(isbnField.getText().strip(), titleField.getText().strip(),
                split(authorsField.getText()), split(subjectsField.getText()), deposit, price);
        CatalogTitle selected = titleTable.getSelectionModel().getSelectedItem();
        call(() -> selected == null ? ctx.api().addTitle(draft) : ctx.api().editTitle(selected.titleId(), draft), t -> {
            Ui.status(message, "Đã lưu " + t.title() + ".", true);
            load(t.titleId());
        });
    }

    @FXML
    private void onAddCopy() {
        CatalogTitle t = titleTable.getSelectionModel().getSelectedItem();
        String barcode = barcodeField.getText().strip();
        if (t == null || !barcode.matches("[A-Za-z0-9-]{3,40}")) {
            Ui.status(message, "Mã sách gồm 3–40 chữ, số hoặc gạch nối.", false);
            return;
        }
        String shelf = shelfField.getText().strip();
        call(() -> ctx.api().addCopy(t.titleId(), barcode, shelf), c -> {
            barcodeField.clear();
            Ui.status(message, "Đã thêm bản sách " + c.barcode() + ".", true);
            load(t.titleId());
        });
    }

    @FXML
    private void onStatus() {
        CatalogCopy c = copyTable.getSelectionModel().getSelectedItem();
        CatalogTitle t = titleTable.getSelectionModel().getSelectedItem();
        String status = STATUS.entrySet().stream().filter(e -> e.getValue().equals(statusBox.getValue()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (c == null || t == null || status == null) {
            return;
        }
        String shelf = shelfField.getText().isBlank() ? c.shelf() : shelfField.getText().strip();
        call(() -> ctx.api().editCopy(c.copyId(), shelf, status), updated -> {
            Ui.status(message, "Đã cập nhật " + updated.barcode() + ".", true);
            load(t.titleId());
        });
    }

    private static <T> void col(TableColumn<T, String> c, Function<T, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
    }

    private <T> void call(java.util.concurrent.Callable<T> work, java.util.function.Consumer<T> done) {
        ctx.run(work, done, e -> Ui.status(message, Ui.message(e), false));
    }

    private void onShow(Runnable load) {
        root.visibleProperty().addListener((obs, old, visible) -> {
            if (visible) {
                load.run();
            }
        });
    }
}
