package shelftap.desktop.ui;

import javafx.beans.binding.BooleanBinding;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.CopyItem;
import shelftap.desktop.api.Page;
import shelftap.desktop.api.TitleSummary;
import shelftap.desktop.api.TitleInput;
import shelftap.desktop.ui.flow.CatalogForm;

import java.util.List;

/** Catalog tab: title search, add/edit/delete title, and the copies of the selected title (barcode, tag, shelf, status). */
public class CatalogController {
    private static final int PAGE_SIZE = 50;

    private final AppContext ctx;
    private boolean loaded;

    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private Button addTitleButton;
    @FXML private Button editTitleButton;
    @FXML private Button deleteTitleButton;
    @FXML private TableView<TitleSummary> titlesTable;
    @FXML private TableColumn<TitleSummary, String> titleCol;
    @FXML private TableColumn<TitleSummary, String> authorsCol;
    @FXML private TableColumn<TitleSummary, String> isbnCol;
    @FXML private TableColumn<TitleSummary, String> availCol;
    @FXML private Label titleMessage;

    @FXML private Label copiesHeader;
    @FXML private TableView<CopyItem> copiesTable;
    @FXML private TableColumn<CopyItem, String> barcodeCol;
    @FXML private TableColumn<CopyItem, String> tagCol;
    @FXML private TableColumn<CopyItem, String> shelfCol;
    @FXML private TableColumn<CopyItem, String> copyStatusCol;
    @FXML private TableColumn<CopyItem, String> onLoanCol;
    @FXML private Button addCopyButton;
    @FXML private Button editCopyButton;
    @FXML private Label copyMessage;

    public CatalogController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.col(titleCol, TitleSummary::title);
        Ui.col(authorsCol, t -> String.join(", ", t.authors()));
        Ui.col(isbnCol, TitleSummary::isbn);
        Ui.col(availCol, t -> String.valueOf(t.copiesAvailable()));
        Ui.col(barcodeCol, CopyItem::barcode);
        Ui.col(tagCol, c -> c.tagId() == null ? "(chưa gắn)" : c.tagId());
        Ui.col(shelfCol, c -> c.shelf() == null ? "" : c.shelf());
        Ui.col(copyStatusCol, c -> CatalogForm.copyStatusLabel(c.status()));
        Ui.col(onLoanCol, c -> c.onLoan() ? "Đang mượn" : "");

        BooleanBinding noTitle = titlesTable.getSelectionModel().selectedItemProperty().isNull().or(ctx.busy());
        searchButton.disableProperty().bind(ctx.busy());
        addTitleButton.disableProperty().bind(ctx.busy());
        editTitleButton.disableProperty().bind(noTitle);
        deleteTitleButton.disableProperty().bind(noTitle);
        addCopyButton.disableProperty().bind(noTitle);
        editCopyButton.disableProperty().bind(copiesTable.getSelectionModel().selectedItemProperty().isNull()
                .or(ctx.busy()));
        titlesTable.getSelectionModel().selectedItemProperty().addListener((obs, o, t) -> loadCopies(t));
        loadCopies(null);
    }

    /** Called when the tab is selected: fills the list once. */
    void onShown() {
        if (!loaded) {
            search(null);
        }
    }

    @FXML
    private void onSearch() {
        search(null);
    }

    private void search(String keepTitleId) {
        String q = searchField.getText() == null ? "" : searchField.getText().strip();
        ctx.run(() -> ctx.api().searchTitles(q, 0, PAGE_SIZE), (Page<TitleSummary> page) -> {
            loaded = true;
            titlesTable.getItems().setAll(page.items());
            page.items().stream().filter(t -> t.titleId().equals(keepTitleId)).findFirst()
                    .ifPresent(t -> titlesTable.getSelectionModel().select(t));
            Ui.status(titleMessage, page.items().isEmpty() ? "Không tìm thấy đầu sách nào."
                    : page.total() + " đầu sách" + (page.total() > page.items().size()
                    ? " (hiện " + page.items().size() + " đầu tiên, hãy tìm cụ thể hơn)" : "") + ".", true);
        }, e -> Ui.status(titleMessage, Ui.message(e), false));
    }

    private void loadCopies(TitleSummary t) {
        if (t == null) {
            copiesHeader.setText("Bản sao");
            copiesTable.getItems().clear();
            return;
        }
        copiesHeader.setText("Bản sao của: " + t.title());
        ctx.run(() -> ctx.api().titleCopies(t.titleId()), (List<CopyItem> items) -> copiesTable.getItems().setAll(items),
                e -> Ui.status(copyMessage, Ui.message(e), false));
    }

    @FXML
    private void onAddTitle() {
        Dialogs.title(null).ifPresent(in -> ctx.run(() -> ctx.api().createTitle(in), d -> {
            Ui.status(titleMessage, "Đã thêm đầu sách " + d.title() + ".", true);
            search(d.titleId());
        }, e -> Ui.status(titleMessage, Ui.message(e), false)));
    }

    @FXML
    private void onEditTitle() {
        TitleSummary t = titlesTable.getSelectionModel().getSelectedItem();
        if (t == null) {
            return;
        }
        Dialogs.title(new TitleInput(t.isbn(), t.title(), t.authors(), t.subjects(), t.coverUrl()))
                .ifPresent(in -> ctx.run(() -> ctx.api().updateTitle(t.titleId(), in), d -> {
                    Ui.status(titleMessage, "Đã cập nhật đầu sách " + d.title() + ".", true);
                    search(d.titleId());
                }, e -> Ui.status(titleMessage, Ui.message(e), false)));
    }

    @FXML
    private void onDeleteTitle() {
        TitleSummary t = titlesTable.getSelectionModel().getSelectedItem();
        if (t == null || !Ui.confirm("Xóa đầu sách \"" + t.title() + "\"? Không thể hoàn tác.")) {
            return;
        }
        ctx.runVoid(() -> ctx.api().deleteTitle(t.titleId()), () -> {
            Ui.status(titleMessage, "Đã xóa đầu sách " + t.title() + ".", true);
            search(null);
        }, e -> Ui.status(titleMessage, e instanceof ApiException a && "CONFLICT".equals(a.code())
                ? "Không xóa được: đầu sách còn bản sao hoặc đặt trước." : Ui.message(e), false));
    }

    @FXML
    private void onAddCopy() {
        TitleSummary t = titlesTable.getSelectionModel().getSelectedItem();
        if (t == null) {
            return;
        }
        Dialogs.copy(ctx, null).ifPresent(in -> ctx.run(() -> ctx.api().createCopy(t.titleId(), in), c -> {
            Ui.status(copyMessage, "Đã thêm bản sao " + c.barcode() + ".", true);
            search(t.titleId());
        }, e -> Ui.status(copyMessage, Ui.message(e), false)));
    }

    @FXML
    private void onEditCopy() {
        CopyItem c = copiesTable.getSelectionModel().getSelectedItem();
        TitleSummary t = titlesTable.getSelectionModel().getSelectedItem();
        if (c == null || t == null) {
            return;
        }
        Dialogs.copy(ctx, c).ifPresent(in -> ctx.run(() -> ctx.api().updateCopy(c.copyId(), in), saved -> {
            Ui.status(copyMessage, "Đã cập nhật bản sao " + saved.barcode() + ".", true);
            search(t.titleId());
        }, e -> Ui.status(copyMessage, Ui.message(e), false)));
    }
}
