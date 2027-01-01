package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.beans.binding.Bindings;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.ManagementApi.AuditRow;
import shelftap.desktop.api.ManagementApi.CardRow;
import shelftap.desktop.api.ManagementApi.LoanTerms;
import java.util.Map;

import java.util.function.Function;

/** Loan policy, issued cards and the audit log (ADMIN; the server refuses everyone else). */
public class AdminController {
    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Label message;
    @FXML private TableView<CardRow> cardTable;
    @FXML private TableColumn<CardRow, String> cIdCol;
    @FXML private TableColumn<CardRow, String> cNameCol;
    @FXML private TableColumn<CardRow, String> cStatusCol;
    @FXML private TableColumn<CardRow, String> cKeyCol;
    @FXML private TableColumn<CardRow, String> cAtCol;
    @FXML private TableView<AuditRow> auditTable;
    @FXML private TableColumn<AuditRow, String> lAtCol;
    @FXML private TableColumn<AuditRow, String> lWhoCol;
    @FXML private TableColumn<AuditRow, String> lActionCol;
    @FXML private TableColumn<AuditRow, String> lTargetCol;
    @FXML private TableColumn<AuditRow, String> lOutcomeCol;
    @FXML private TextField daysField;
    @FXML private TextField maxField;
    @FXML private TextField renewField;
    @FXML private TextField fineField;
    @FXML private Button savePolicyButton;
    @FXML private Button lostButton;
    @FXML private Button revokeButton;
    @FXML private Button activateButton;

    public AdminController(AppContext ctx) {
        this.ctx = ctx;
    }

    private static final Map<String, String> STATUS = Map.of(LibraryApi.CARD_ACTIVE, "Hoạt động",
            LibraryApi.CARD_BLOCKED, "Bị khóa", LibraryApi.CARD_LOST, "Báo mất", LibraryApi.CARD_REVOKED, "Đã thu hồi");

    @FXML
    private void initialize() {
        col(cIdCol, CardRow::cardId);
        col(cNameCol, CardRow::fullName);
        col(cStatusCol, c -> STATUS.getOrDefault(c.status(), c.status()));
        col(cKeyCol, c -> c.keyRegistered() ? "Đã đăng ký" : "Chưa có");
        col(cAtCol, c -> Ui.date(c.issuedAt()));
        col(lAtCol, a -> a.at() == null ? "" : Ui.dateTime(a.at()));
        col(lWhoCol, AuditRow::actorType);
        col(lActionCol, AuditRow::action);
        col(lTargetCol, AuditRow::target);
        col(lOutcomeCol, AuditRow::outcome);
        savePolicyButton.disableProperty().bind(ctx.busy());
        var selected = cardTable.getSelectionModel().selectedItemProperty();
        var unusable = ctx.busy().or(Bindings.createBooleanBinding(
                () -> selected.get() == null || LibraryApi.CARD_REVOKED.equals(selected.get().status()), selected));
        lostButton.disableProperty().bind(unusable);
        revokeButton.disableProperty().bind(unusable);
        activateButton.disableProperty().bind(unusable);
        onShow(() -> {
            loadPolicy();
            loadCards();
        });
    }

    private void loadPolicy() {
        call(() -> ctx.api().loanTerms(), this::show);
    }

    private void show(LoanTerms t) {
        daysField.setText(String.valueOf(t.days()));
        maxField.setText(String.valueOf(t.maxLoans()));
        renewField.setText(String.valueOf(t.maxRenewals()));
        fineField.setText(String.valueOf(t.finePerDayVnd()));
    }

    private void loadCards() {
        call(() -> ctx.api().allCards(), cardTable.getItems()::setAll);
        call(() -> ctx.api().recentAudit(100), auditTable.getItems()::setAll);
    }

    @FXML
    private void onSavePolicy() {
        LoanTerms terms;
        try {
            terms = new LoanTerms(Integer.parseInt(daysField.getText().strip()), Integer.parseInt(maxField.getText().strip()),
                    Integer.parseInt(renewField.getText().strip()), Integer.parseInt(fineField.getText().strip()));
        } catch (NumberFormatException e) {
            Ui.status(message, "Bốn ô chính sách phải là số nguyên.", false);
            return;
        }
        call(() -> ctx.api().saveLoanTerms(terms), t -> {
            show(t);
            Ui.status(message, "Đã lưu chính sách mượn.", true);
            loadCards();
        });
    }

    @FXML
    private void onLost() {
        change(LibraryApi.CARD_LOST, "Báo mất thẻ");
    }

    @FXML
    private void onRevoke() {
        change(LibraryApi.CARD_REVOKED, "Thu hồi vĩnh viễn thẻ");
    }

    @FXML
    private void onActivate() {
        change(LibraryApi.CARD_ACTIVE, "Kích hoạt lại thẻ");
    }

    private void change(String status, String what) {
        CardRow c = cardTable.getSelectionModel().getSelectedItem();
        if (c == null || !Ui.confirm(what + " " + c.cardId() + " của " + c.fullName() + "?")) {
            return;
        }
        call(() -> {
            ctx.api().setCardStatus(c.cardId(), status);
            return status;
        }, done -> {
            Ui.status(message, "Đã cập nhật trạng thái thẻ.", true);
            loadCards();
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
