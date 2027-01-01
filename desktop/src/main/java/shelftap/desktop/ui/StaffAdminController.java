package shelftap.desktop.ui;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.StaffAccount;

import java.util.function.Function;

/** The librarian accounts, for the admin only (the server refuses everyone else). */
public class StaffAdminController {
    private static final int MIN_PASSWORD = 10;

    private final AppContext ctx;

    @FXML private Node root;
    @FXML private TextField newName;
    @FXML private PasswordField newPassword;
    @FXML private Button createButton;
    @FXML private TableView<StaffAccount> table;
    @FXML private TableColumn<StaffAccount, String> nameCol;
    @FXML private TableColumn<StaffAccount, String> roleCol;
    @FXML private TableColumn<StaffAccount, String> activeCol;
    @FXML private TableColumn<StaffAccount, String> createdCol;
    @FXML private Button toggleButton;
    @FXML private PasswordField resetPassword;
    @FXML private Button resetButton;
    @FXML private Label message;

    public StaffAdminController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        col(nameCol, StaffAccount::username);
        col(roleCol, a -> LibraryApi.ROLE_ADMIN.equals(a.role()) ? "Quản trị viên" : "Thủ thư");
        col(activeCol, a -> a.active() ? "Đang dùng" : "Đã khóa");
        col(createdCol, a -> Ui.date(a.createdAt()));
        createButton.disableProperty().bind(ctx.busy());
        var notALibrarian = ctx.busy().or(Bindings.createBooleanBinding(() -> {
            StaffAccount a = table.getSelectionModel().getSelectedItem();
            return a == null || LibraryApi.ROLE_ADMIN.equals(a.role());
        }, table.getSelectionModel().selectedItemProperty()));
        toggleButton.disableProperty().bind(notALibrarian);
        resetButton.disableProperty().bind(notALibrarian);
        table.getSelectionModel().selectedItemProperty().addListener((obs, old, a) ->
                toggleButton.setText(a != null && !a.active() ? "Mở khóa tài khoản" : "Khóa tài khoản"));
        root.visibleProperty().addListener((obs, old, visible) -> {
            if (visible) {
                load();
            }
        });
    }

    private static void col(TableColumn<StaffAccount, String> c, Function<StaffAccount, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
    }

    private void load() {
        ctx.run(ctx.api()::staffAccounts, list -> table.getItems().setAll(list), e -> Ui.status(message, Ui.message(e), false));
    }

    @FXML
    private void onCreate() {
        String name = newName.getText() == null ? "" : newName.getText().strip();
        String password = newPassword.getText();
        if (!name.matches("[A-Za-z0-9._-]{3,50}")) {
            Ui.status(message, "Tên đăng nhập gồm 3–50 ký tự: chữ không dấu, số, dấu . _ -", false);
        } else if (password.length() < MIN_PASSWORD) {
            Ui.status(message, "Mật khẩu cần ít nhất " + MIN_PASSWORD + " ký tự.", false);
        } else {
            ctx.run(() -> ctx.api().createStaff(name, password), a -> {
                newName.clear();
                newPassword.clear();
                Ui.status(message, "Đã tạo tài khoản thủ thư " + a.username() + ".", true);
                load();
            }, e -> Ui.status(message, Ui.message(e), false));
        }
    }

    @FXML
    private void onToggle() {
        StaffAccount a = table.getSelectionModel().getSelectedItem();
        if (a == null || (a.active() && !Ui.confirm("Khóa tài khoản " + a.username() + "?"))) {
            return;
        }
        ctx.run(() -> ctx.api().updateStaff(a.staffId(), !a.active(), null), updated -> {
            Ui.status(message, (updated.active() ? "Đã mở khóa " : "Đã khóa ") + updated.username() + ".", true);
            load();
        }, e -> Ui.status(message, Ui.message(e), false));
    }

    @FXML
    private void onReset() {
        StaffAccount a = table.getSelectionModel().getSelectedItem();
        String password = resetPassword.getText();
        if (a == null) {
            return;
        }
        if (password.length() < MIN_PASSWORD) {
            Ui.status(message, "Mật khẩu cần ít nhất " + MIN_PASSWORD + " ký tự.", false);
            return;
        }
        ctx.run(() -> ctx.api().updateStaff(a.staffId(), null, password), updated -> {
            resetPassword.clear();
            Ui.status(message, "Đã đổi mật khẩu của " + updated.username() + ".", true);
        }, e -> Ui.status(message, Ui.message(e), false));
    }
}
