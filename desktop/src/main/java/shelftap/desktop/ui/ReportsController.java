package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import shelftap.desktop.api.ActiveRow;
import shelftap.desktop.api.OverdueRow;
import shelftap.desktop.api.PopularRow;

import java.util.List;
import java.util.function.Function;

/** Reports tab: overdue loans, popular titles and active members (the last two over the last N days, top M). */
public class ReportsController {
    static final int MAX_DAYS = 365;
    static final int MAX_LIMIT = 100;

    private final AppContext ctx;
    private boolean overdueLoaded;

    @FXML private Button overdueButton;
    @FXML private TableView<OverdueRow> overdueTable;
    @FXML private TableColumn<OverdueRow, String> odMemberCol;
    @FXML private TableColumn<OverdueRow, String> odTitleCol;
    @FXML private TableColumn<OverdueRow, String> odBarcodeCol;
    @FXML private TableColumn<OverdueRow, String> odDueCol;
    @FXML private TableColumn<OverdueRow, String> odDaysCol;
    @FXML private Label overdueMessage;

    @FXML private TextField popDays;
    @FXML private TextField popLimit;
    @FXML private Button popButton;
    @FXML private TableView<PopularRow> popTable;
    @FXML private TableColumn<PopularRow, String> popRankCol;
    @FXML private TableColumn<PopularRow, String> popTitleCol;
    @FXML private TableColumn<PopularRow, String> popLoansCol;
    @FXML private Label popMessage;

    @FXML private TextField actDays;
    @FXML private TextField actLimit;
    @FXML private Button actButton;
    @FXML private TableView<ActiveRow> actTable;
    @FXML private TableColumn<ActiveRow, String> actRankCol;
    @FXML private TableColumn<ActiveRow, String> actMemberCol;
    @FXML private TableColumn<ActiveRow, String> actLoansCol;
    @FXML private Label actMessage;

    public ReportsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.col(odMemberCol, r -> r.fullName() == null ? "" : r.fullName());
        Ui.col(odTitleCol, OverdueRow::title);
        Ui.col(odBarcodeCol, OverdueRow::barcode);
        Ui.col(odDueCol, r -> Ui.date(r.dueAt()));
        Ui.col(odDaysCol, r -> String.valueOf(r.daysOverdue()));
        rank(popRankCol, popTable);
        Ui.col(popTitleCol, PopularRow::title);
        Ui.col(popLoansCol, r -> String.valueOf(r.loans()));
        rank(actRankCol, actTable);
        Ui.col(actMemberCol, r -> r.fullName() == null ? "" : r.fullName());
        Ui.col(actLoansCol, r -> String.valueOf(r.loans()));
        Ui.digitsOnly(popDays, 3);
        Ui.digitsOnly(popLimit, 3);
        Ui.digitsOnly(actDays, 3);
        Ui.digitsOnly(actLimit, 3);
        overdueButton.disableProperty().bind(ctx.busy());
        popButton.disableProperty().bind(ctx.busy());
        actButton.disableProperty().bind(ctx.busy());
    }

    private static <S> void rank(TableColumn<S, String> c, TableView<S> table) {
        c.setCellValueFactory(cd -> new javafx.beans.property.ReadOnlyStringWrapper(
                String.valueOf(table.getItems().indexOf(cd.getValue()) + 1)));
    }

    /** Called when the tab is selected: loads the overdue list once (each load is an audited read). */
    void onShown() {
        if (!overdueLoaded) {
            onOverdue();
        }
    }

    @FXML
    private void onOverdue() {
        ctx.run(() -> ctx.api().overdueReport(), (List<OverdueRow> rows) -> {
            overdueLoaded = true;
            overdueTable.getItems().setAll(rows);
            Ui.status(overdueMessage, rows.isEmpty() ? "Không có sách quá hạn." : rows.size() + " lượt mượn quá hạn.", true);
        }, e -> Ui.status(overdueMessage, Ui.message(e), false));
    }

    @FXML
    private void onPopular() {
        int[] p = range(popDays, popLimit, popMessage);
        if (p == null) {
            return;
        }
        ctx.run(() -> ctx.api().popularReport(p[0], p[1]), (List<PopularRow> rows) -> {
            popTable.getItems().setAll(rows);
            Ui.status(popMessage, rows.isEmpty() ? "Không có lượt mượn trong " + p[0] + " ngày qua."
                    : "Top " + rows.size() + " đầu sách trong " + p[0] + " ngày qua.", true);
        }, e -> Ui.status(popMessage, Ui.message(e), false));
    }

    @FXML
    private void onActive() {
        int[] p = range(actDays, actLimit, actMessage);
        if (p == null) {
            return;
        }
        ctx.run(() -> ctx.api().activeMembersReport(p[0], p[1]), (List<ActiveRow> rows) -> {
            actTable.getItems().setAll(rows);
            Ui.status(actMessage, rows.isEmpty() ? "Không có lượt mượn trong " + p[0] + " ngày qua."
                    : "Top " + rows.size() + " thành viên trong " + p[0] + " ngày qua.", true);
        }, e -> Ui.status(actMessage, Ui.message(e), false));
    }

    /** {days, limit} from two fields, or null (with the problem shown in {@code message}). */
    private static int[] range(TextField days, TextField limit, Label message) {
        Integer d = parse(days.getText(), MAX_DAYS);
        Integer l = parse(limit.getText(), MAX_LIMIT);
        if (d == null || l == null) {
            Ui.status(message, "Số ngày phải từ 1 đến " + MAX_DAYS + ", số dòng từ 1 đến " + MAX_LIMIT + ".", false);
            return null;
        }
        return new int[] {d, l};
    }

    /** The integer in 1..max, or null. */
    static Integer parse(String text, int max) {
        try {
            int v = Integer.parseInt(text == null ? "" : text.strip());
            return v >= 1 && v <= max ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
