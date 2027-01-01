package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.beans.binding.Bindings;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import shelftap.desktop.api.ManagementApi.FineRow;
import shelftap.desktop.api.ManagementApi.MemberCount;
import shelftap.desktop.api.ManagementApi.OverdueRow;
import shelftap.desktop.api.ManagementApi.TitleCount;

import java.util.function.Function;

/** Overdue loans, fines and loan counts (staff). */
public class ReportsController {
    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Label message;
    @FXML private TableView<OverdueRow> overdueTable;
    @FXML private TableColumn<OverdueRow, String> oNameCol;
    @FXML private TableColumn<OverdueRow, String> oTitleCol;
    @FXML private TableColumn<OverdueRow, String> oCodeCol;
    @FXML private TableColumn<OverdueRow, String> oDueCol;
    @FXML private TableColumn<OverdueRow, String> oDaysCol;
    @FXML private TableColumn<OverdueRow, String> oFineCol;
    @FXML private TableView<FineRow> fineTable;
    @FXML private TableColumn<FineRow, String> fNameCol;
    @FXML private TableColumn<FineRow, String> fAmountCol;
    @FXML private TableColumn<FineRow, String> fAtCol;
    @FXML private TableColumn<FineRow, String> fPaidCol;
    @FXML private TableView<TitleCount> popularTable;
    @FXML private TableColumn<TitleCount, String> pTitleCol;
    @FXML private TableColumn<TitleCount, String> pCountCol;
    @FXML private TableView<MemberCount> activeTable;
    @FXML private TableColumn<MemberCount, String> aNameCol;
    @FXML private TableColumn<MemberCount, String> aCountCol;
    @FXML private ComboBox<String> daysBox;
    @FXML private CheckBox unpaidOnly;
    @FXML private Button payButton;

    public ReportsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        col(oNameCol, OverdueRow::fullName);
        col(oTitleCol, OverdueRow::title);
        col(oCodeCol, OverdueRow::barcode);
        col(oDueCol, r -> Ui.date(r.dueAt()));
        col(oDaysCol, r -> String.valueOf(r.daysLate()));
        col(oFineCol, r -> Ui.vnd(r.fineVnd()));
        col(fNameCol, FineRow::fullName);
        col(fAmountCol, r -> Ui.vnd(r.amountVnd()));
        col(fAtCol, r -> Ui.date(r.assessedAt()));
        col(fPaidCol, r -> r.paidAt() == null ? "Chưa" : Ui.date(r.paidAt()));
        col(pTitleCol, TitleCount::title);
        col(pCountCol, r -> String.valueOf(r.loans()));
        col(aNameCol, MemberCount::fullName);
        col(aCountCol, r -> String.valueOf(r.loans()));
        daysBox.getItems().setAll("7 ngày", "30 ngày", "90 ngày", "365 ngày");
        daysBox.setValue("30 ngày");
        payButton.disableProperty().bind(ctx.busy().or(Bindings.createBooleanBinding(() -> {
            FineRow r = fineTable.getSelectionModel().getSelectedItem();
            return r == null || r.paidAt() != null;
        }, fineTable.getSelectionModel().selectedItemProperty())));
        onShow(this::onReload);
    }

    @FXML
    private void onReload() {
        int days = Integer.parseInt(daysBox.getValue().split(" ")[0]);
        boolean unpaid = unpaidOnly.isSelected();
        call(() -> ctx.api().overdueReport(), overdueTable.getItems()::setAll);
        call(() -> ctx.api().fineReport(unpaid), fineTable.getItems()::setAll);
        call(() -> ctx.api().popularTitles(days), popularTable.getItems()::setAll);
        call(() -> ctx.api().activeMembers(days), activeTable.getItems()::setAll);
    }

    @FXML
    private void onPay() {
        FineRow r = fineTable.getSelectionModel().getSelectedItem();
        if (r == null || !Ui.confirm("Đã thu " + Ui.vnd(r.amountVnd()) + " tiền mặt của " + r.fullName() + "?")) {
            return;
        }
        call(() -> ctx.api().payFine(r.fineId()), f -> {
            Ui.status(message, "Đã ghi nhận thu tiền phạt.", true);
            onReload();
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
