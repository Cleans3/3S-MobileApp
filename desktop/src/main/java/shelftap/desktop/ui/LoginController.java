package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.ui.flow.StaffLogin;

/** Librarian login. Errors are the API's generic text: it never says whether the name or the password was wrong. */
public class LoginController {
    private final AppContext ctx;

    @FXML private TextField username;
    @FXML private PasswordField password;
    @FXML private Button loginButton;
    @FXML private Label message;
    @FXML private Label hint;

    public LoginController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        loginButton.disableProperty().bind(ctx.busy());
        if (ctx.api() instanceof FakeLibraryApi) {
            hint.setText("Máy chủ giả lập (SHELFTAP_API=fake): tài khoản " + FakeLibraryApi.LIBRARIAN_USERNAME
                    + " / " + FakeLibraryApi.LIBRARIAN_PASSWORD + "; quản trị: " + FakeLibraryApi.ADMIN_USERNAME
                    + " / " + FakeLibraryApi.ADMIN_PASSWORD);
        }
        Platform.runLater(username::requestFocus);
    }

    @FXML
    private void onLogin() {
        String user = username.getText() == null ? "" : username.getText().strip();
        String pass = password.getText();
        password.clear();
        if (user.isEmpty() || pass == null || pass.isEmpty()) {
            Ui.status(message, "Vui lòng nhập tên đăng nhập và mật khẩu.", false);
            return;
        }
        Ui.status(message, "Đang đăng nhập...", true);
        // The forced password change (a new or reset account) happens before the main window is shown.
        ctx.run(() -> StaffLogin.run(ctx.api(), user, pass, FxPrompts.forcedChange()),
                me -> {
                    if (me.isPresent()) {
                        ctx.navigator().showMain();
                    } else {
                        Ui.status(message, "Chưa đổi mật khẩu nên chưa đăng nhập được. Hãy đăng nhập lại và đặt mật khẩu mới.",
                                false);
                        password.requestFocus();
                    }
                },
                e -> {
                    // ApiException messages are generic for INVALID_CREDENTIALS; anything else gets a generic text too.
                    String text = e instanceof ApiException ? e.getMessage() : "Đăng nhập không thành công. " + Ui.message(e);
                    Ui.status(message, text, false);
                    password.requestFocus();
                });
    }
}
