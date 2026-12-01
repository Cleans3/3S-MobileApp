package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.StaffSession;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.SimulatedCard;

/**
 * Main window: top bar (librarian, simulated-card buttons, logout), the Thủ thư / Kiosk tabs, and the card status bar
 * (C8: card ID, state, tries left, PIN verified), refreshed after every background job.
 */
public class MainController {
    private final AppContext ctx;

    @FXML private Label staffLabel;
    @FXML private Button reinsertButton;
    @FXML private Button newBlankButton;
    @FXML private Button logoutButton;
    @FXML private Label cardLabel;
    @FXML private Label sessionLabel;
    @FXML private ProgressIndicator busyIndicator;
    @FXML private Label backendLabel;

    public MainController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        staffLabel.setText(ctx.api().currentStaff()
                .map(StaffSession::username)
                .map(u -> "Thủ thư: " + u)
                .orElse("Chưa đăng nhập"));
        boolean simulated = ctx.card() instanceof SimulatedCard;
        newBlankButton.setVisible(simulated);
        newBlankButton.setManaged(simulated);
        reinsertButton.disableProperty().bind(ctx.busy());
        newBlankButton.disableProperty().bind(ctx.busy());
        logoutButton.disableProperty().bind(ctx.busy());
        busyIndicator.visibleProperty().bind(ctx.busy());
        backendLabel.setText((simulated ? "Thẻ giả lập" : "Đầu đọc thẻ") + " · "
                + (ctx.api() instanceof FakeLibraryApi ? "máy chủ giả lập" : "máy chủ thật"));

        ctx.cardStatus().addListener((obs, old, s) -> show(s));
        ctx.cardStatusError().addListener((obs, old, e) -> show(ctx.cardStatus().get()));
        show(ctx.cardStatus().get());
        ctx.refreshCardStatus();
    }

    private void show(CardStatus s) {
        cardLabel.getStyleClass().remove("status-blocked");
        if (s == null) {
            String err = ctx.cardStatusError().get();
            cardLabel.setText("Thẻ: " + (err == null ? "đang đọc..." : "không đọc được (" + err + ")"));
            sessionLabel.setText("");
            return;
        }
        cardLabel.setText("Thẻ: " + Ui.describe(s));
        if (s.state() == CardStatus.State.BLOCKED) {
            cardLabel.getStyleClass().add("status-blocked");
        }
        sessionLabel.setText(s.state() == CardStatus.State.BLANK ? ""
                : "PIN: " + (s.pinOk() ? "đã xác thực" : "chưa xác thực")
                + (s.adminOk() ? " · Quyền quản trị: có" : "")
                + (s.photoComplete() ? " · Có ảnh" : " · Chưa có ảnh"));
    }

    @FXML
    private void onReinsert() {
        ctx.reinsertCard(null);
    }

    @FXML
    private void onNewBlank() {
        if (!(ctx.card() instanceof SimulatedCard sim)) {
            return;
        }
        if (!Ui.confirm("Bỏ thẻ giả lập hiện tại và cắm một thẻ trắng mới?\n"
                + "Mọi dữ liệu trên thẻ hiện tại (PIN, hồ sơ, ảnh) sẽ mất; dòng thẻ trên máy chủ vẫn còn.")) {
            return;
        }
        ctx.runVoid(() -> {
            try {
                ctx.memberSession().logout();
            } catch (RuntimeException ignored) {
                // always replace card
            }
            sim.newBlankCard();
        }, () -> ctx.cardGeneration().set(ctx.cardGeneration().get() + 1), Ui::showError);
    }

    @FXML
    private void onLogout() {
        ctx.selectedMember().set(null);
        ctx.runVoid(() -> {
            try {
                ctx.memberSession().logout();
            } catch (RuntimeException ignored) {
                // best effort
            }
            try {
                ctx.card().reinsert(); // end any PIN/admin session on the card
            } catch (RuntimeException ignored) {
                // no card: nothing to end
            }
            ctx.api().logout();
        }, () -> {
            ctx.cardGeneration().set(ctx.cardGeneration().get() + 1);
            ctx.navigator().showLogin();
        }, e -> {
            Ui.showError(e);
            ctx.navigator().showLogin();
        });
    }
}
