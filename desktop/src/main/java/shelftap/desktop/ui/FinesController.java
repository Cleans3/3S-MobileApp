package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import shelftap.desktop.api.FineEntry;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.Page;

/** Fines tab: every member's fines (unpaid by default) with desk cash payment, paged. */
public class FinesController {
    private static final int PAGE_SIZE = 20;

    private final AppContext ctx;
    private int page;
    private boolean loaded;

    @FXML private ComboBox<String> statusBox;
    @FXML private Button reloadButton;
    @FXML private Button prevButton;
    @FXML private Button nextButton;
    @FXML private Label pageLabel;
    @FXML private TableView<FineEntry> table;
    @FXML private TableColumn<FineEntry, String> memberCol;
    @FXML private TableColumn<FineEntry, String> titleCol;
    @FXML private TableColumn<FineEntry, String> amountCol;
    @FXML private TableColumn<FineEntry, String> statusCol;
    @FXML private TableColumn<FineEntry, FineEntry> actionCol;
    @FXML private Label message;

    public FinesController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        statusBox.setItems(FXCollections.observableArrayList(LibraryApi.FINE_FILTERS));
        statusBox.setConverter(Dialogs.labelConverter(FinesController::filterLabel));
        statusBox.setValue("UNPAID");
        statusBox.valueProperty().addListener((obs, o, n) -> {
            page = 0;
            reload();
        });
        Ui.col(memberCol, f -> f.fullName() == null ? "(thành viên đã xóa dữ liệu)" : f.fullName());
        Ui.col(titleCol, f -> f.title() == null ? "—" : f.title()); // null once the loan is anonymised
        Ui.col(amountCol, f -> Ui.fineAmount(f.amountVnd(), f.kind()));
        Ui.col(statusCol, f -> f.isUnpaid() ? "Chưa thu" : "Đã thu (" + Ui.dateTime(f.paidAt()) + ")");
        actionCol.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        actionCol.setCellFactory(c -> new TableCell<>() {
            private final Button pay = new Button("Ghi nhận đã thu");

            {
                pay.setOnAction(e -> {
                    FineEntry f = getItem();
                    if (f != null) {
                        onPay(f);
                    }
                });
            }

            @Override
            protected void updateItem(FineEntry fine, boolean empty) {
                super.updateItem(fine, empty);
                if (empty || fine == null || !fine.isUnpaid()) {
                    setGraphic(null);
                } else {
                    pay.setDisable(ctx.busy().get());
                    setGraphic(pay);
                }
            }
        });
        ctx.busy().addListener((obs, o, b) -> table.refresh());
        reloadButton.disableProperty().bind(ctx.busy());
        prevButton.disableProperty().bind(ctx.busy());
        nextButton.disableProperty().bind(ctx.busy());
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (loaded && table.getScene() != null && table.getScene().getWindow() != null) {
                reload();
            }
        });
    }

    static String filterLabel(String filter) {
        return switch (filter) {
            case "UNPAID" -> "Chưa thu";
            case "PAID" -> "Đã thu";
            default -> "Tất cả";
        };
    }

    /** Called when the tab is selected: loads the first page once. */
    void onShown() {
        if (!loaded) {
            reload();
        }
    }

    @FXML
    private void onReload() {
        reload();
    }

    @FXML
    private void onPrev() {
        if (page > 0) {
            page--;
            reload();
        }
    }

    @FXML
    private void onNext() {
        page++;
        reload();
    }

    private void reload() {
        String status = statusBox.getValue();
        int wanted = page;
        ctx.run(() -> ctx.api().fines(status, wanted, PAGE_SIZE), (Page<FineEntry> p) -> {
            loaded = true;
            if (p.items().isEmpty() && wanted > 0) {
                page = wanted - 1; // paged past the end (e.g. the last row was just paid)
                reload();
                return;
            }
            table.getItems().setAll(p.items());
            long pages = Math.max(1, (p.total() + PAGE_SIZE - 1) / PAGE_SIZE);
            pageLabel.setText("Trang " + (wanted + 1) + "/" + pages + " · " + p.total() + " khoản");
            prevButton.setVisible(wanted > 0);
            nextButton.setVisible(wanted + 1 < pages);
            Ui.status(message, p.total() == 0 ? "Không có khoản phạt nào." : "", true);
        }, e -> Ui.status(message, Ui.message(e), false));
    }

    private void onPay(FineEntry fine) {
        if (!Ui.confirm("Ghi nhận đã thu khoản phạt " + Ui.vnd(fine.amountVnd())
                + (fine.fullName() == null ? "" : " của " + fine.fullName()) + "?")) {
            return;
        }
        ctx.run(() -> ctx.api().payFine(fine.fineId()), paid -> {
            Ui.status(message, "Đã ghi nhận thu tiền phạt " + Ui.vnd(paid.amountVnd()) + ".", true);
            ctx.serverDataChanged(); // reloads this list and the member screen
        }, e -> Ui.status(message, Ui.message(e), false));
    }
}
