package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.util.PinRules;

/** Unlock / reset PIN (mo-ta-bai-toan §9.2) through {@link shelftap.desktop.ui.flow.CardFlows#unlock}. */
public class UnlockController {
    private final AppContext ctx;

    @FXML private Label cardInfo;
    @FXML private Button readButton;
    @FXML private PasswordField pin1;
    @FXML private PasswordField pin2;
    @FXML private Button unlockButton;
    @FXML private Label message;

    public UnlockController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.digitsOnly(pin1, PinRules.LENGTH);
        Ui.digitsOnly(pin2, PinRules.LENGTH);
        readButton.disableProperty().bind(ctx.busy());
        unlockButton.disableProperty().bind(ctx.busy());
        ctx.cardStatus().addListener((obs, o, s) -> showCard(s));
        showCard(ctx.cardStatus().get());
    }

    private void showCard(CardStatus s) {
        cardInfo.setText(Ui.describe(s));
        cardInfo.getStyleClass().remove("status-blocked");
        if (s != null && s.state() == CardStatus.State.BLOCKED) {
            cardInfo.getStyleClass().add("status-blocked");
        }
    }

    @FXML
    private void onRead() {
        ctx.refreshCardStatus();
    }

    @FXML
    private void onUnlock() {
        String p1 = pin1.getText();
        String p2 = pin2.getText();
        pin1.clear();
        pin2.clear();
        String weak = PinRules.problem(p1, p2);
        if (weak != null) {
            Ui.status(message, weak + " Mời thành viên nhập lại.", false);
            pin1.requestFocus();
            return;
        }
        CardStatus s = ctx.cardStatus().get();
        if (s == null || s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Không có thẻ đã phát hành trong đầu đọc.", false);
            return;
        }
        if (!Ui.confirm("Đặt lại PIN cho thẻ " + s.cardIdHex().toUpperCase()
                + "?\nThủ thư đã kiểm tra giấy tờ (CCCD) của thành viên chưa?")) {
            return;
        }
        Ui.status(message, "Đang mở khóa...", true);
        ctx.run(() -> ctx.flows().unlock(p1, p2), cardId -> {
            Ui.status(message, "Đã mở khóa thẻ " + cardId + " và đặt PIN mới. Số lần thử đã về 3; trạng thái trên máy chủ: Đang dùng.", true);
            ctx.serverDataChanged();
        }, e -> {
            Ui.status(message, "Mở khóa thất bại: " + Ui.message(e), false);
            ctx.serverDataChanged();
        });
    }
}
