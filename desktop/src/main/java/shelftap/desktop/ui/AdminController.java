package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.Policy;
import shelftap.desktop.api.StaffItem;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.StaffForm;

import java.util.List;
import java.util.Map;

/** Admin tab (ADMIN only): staff accounts (create, role/active, password reset) and the read-only loan policy. */
public class AdminController {
    private final AppContext ctx;
    private boolean loaded;

    @FXML private Button addButton;
    @FXML private Button editButton;
    @FXML private Button passwordButton;
    @FXML private Button reloadButton;
    @FXML private TableView<StaffItem> table;
    @FXML private TableColumn<StaffItem, String> userCol;
    @FXML private TableColumn<StaffItem, String> emailCol;
    @FXML private TableColumn<StaffItem, String> roleCol;
    @FXML private TableColumn<StaffItem, String> activeCol;
    @FXML private TableColumn<StaffItem, String> createdCol;
    @FXML private Label message;

    @FXML private Label loanDays;
    @FXML private Label maxLoans;
    @FXML private Label maxRenewals;
    @FXML private Label finePerDay;
    @FXML private Label feeStudent;
    @FXML private Label feeStaff;
    @FXML private Label feePublic;
    @FXML private Label policyMessage;

    public AdminController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.col(userCol, StaffItem::username);
        Ui.col(emailCol, s -> Ui.orDash(s.email()));
        Ui.col(roleCol, s -> StaffForm.roleLabel(s.role()));
        Ui.col(activeCol, s -> s.active() ? "Hoạt động" : "Đã khóa");
        Ui.col(createdCol, s -> Ui.dateTime(s.createdAt()));
        addButton.disableProperty().bind(ctx.busy());
        reloadButton.disableProperty().bind(ctx.busy());
        editButton.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull().or(ctx.busy()));
        passwordButton.disableProperty().bind(editButton.disableProperty());
    }

    /** Called when the tab is selected: loads the accounts and the policy once. */
    void onShown() {
        if (!loaded) {
            onReload();
        }
    }

    @FXML
    private void onReload() {
        ctx.run(() -> ctx.api().staff(), (List<StaffItem> rows) -> {
            loaded = true;
            table.getItems().setAll(rows);
            Ui.status(message, rows.size() + " tài khoản.", true);
        }, e -> Ui.status(message, Ui.message(e), false));
        ctx.run(() -> ctx.api().policy(), this::showPolicy, e -> Ui.status(policyMessage, Ui.message(e), false));
    }

    private void showPolicy(Policy p) {
        loanDays.setText(p.loanDays() + " ngày");
        maxLoans.setText(p.maxLoans() + " cuốn");
        maxRenewals.setText(p.maxRenewals() + " lần");
        finePerDay.setText(Ui.vnd(p.finePerDayVnd()) + " mỗi ngày quá hạn");
        Map<String, Long> fees = p.annualFeeVnd();
        feeStudent.setText(fee(fees, "STUDENT"));
        feeStaff.setText(fee(fees, "STAFF"));
        feePublic.setText(fee(fees, "PUBLIC"));
        Ui.status(policyMessage, "Chỉ xem. Quy định được đặt trong cấu hình máy chủ.", true);
    }

    private static String fee(Map<String, Long> fees, String type) {
        Long v = fees.get(type);
        return CardFlows.memberTypeLabel(type) + ": " + (v == null ? "–" : Ui.vnd(v) + " mỗi năm");
    }

    @FXML
    private void onAdd() {
        Dialogs.newStaff().ifPresent(n -> ctx.run(
                () -> ctx.api().createStaff(n.username(), n.email(), n.password(), n.role()),
                s -> {
                    Ui.status(message, "Đã tạo tài khoản " + s.username() + ". "
                            + StaffForm.emailResult(n.email(), s.emailSent()), true);
                    onReload();
                    Dialogs.createdAccount("Đã tạo tài khoản " + s.username(), s.username(), n.email(), n.password(),
                            s.emailSent());
                }, e -> Ui.status(message, Ui.message(e), false)));
    }

    @FXML
    private void onEdit() {
        StaffItem s = table.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        Dialogs.staffChange(s).ifPresent(c -> ctx.run(() -> ctx.api().updateStaff(s.staffId(), c.role(), c.active()),
                saved -> {
                    Ui.status(message, "Đã cập nhật tài khoản " + saved.username() + ".", true);
                    onReload();
                }, e -> Ui.status(message, e instanceof ApiException a && "CONFLICT".equals(a.code())
                        ? "Không thể tự hạ quyền hoặc tự khóa tài khoản của chính mình." : Ui.message(e), false)));
    }

    @FXML
    private void onPassword() {
        StaffItem s = table.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        boolean self = ctx.api().currentStaff().map(c -> s.staffId().equals(c.staffId())).orElse(false);
        Dialogs.staffPassword(s).ifPresent(p -> ctx.runVoid(() -> ctx.api().resetStaffPassword(s.staffId(), p),
                () -> {
                    if (self) {
                        endOwnSession();
                    } else {
                        Ui.status(message, "Đã đặt lại mật khẩu của " + s.username()
                                + ". Các phiên đăng nhập của tài khoản này đã bị thu hồi.", true);
                    }
                }, e -> Ui.status(message, Ui.message(e), false)));
    }

    /** Resetting its own password ends the caller's session on the server: drop the tokens and go back to login. */
    private void endOwnSession() {
        ctx.selectedMember().set(null);
        ctx.runVoid(() -> ctx.api().logout(), () -> {
            Ui.showInfo("Đã đổi mật khẩu. Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại.");
            ctx.showAfterLogout();
        }, e -> ctx.showAfterLogout());
    }
}
