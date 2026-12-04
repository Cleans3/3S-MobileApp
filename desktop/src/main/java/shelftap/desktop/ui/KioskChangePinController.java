package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PinRules;

/** Kiosk change PIN (C3, mo-ta-bai-toan §9.4) through {@link CardFlows#changePin}. */
public class KioskChangePinController {
    private final AppContext ctx;

    @FXML private PasswordField oldPin;
    @FXML private PasswordField newPin;
    @FXML private PasswordField newPin2;
    @FXML private Button changeButton;
    @FXML private Label message;

    public KioskChangePinController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.digitsOnly(oldPin, PinRules.LENGTH);
        Ui.digitsOnly(newPin, PinRules.LENGTH);
        Ui.digitsOnly(newPin2, PinRules.LENGTH);
        changeButton.disableProperty().bind(ctx.busy());
        ctx.cardGeneration().addListener((obs, o, n) -> {
            clearFields();
            message.setText("");
        });
    }

    private void clearFields() {
        oldPin.clear();
        newPin.clear();
        newPin2.clear();
    }

    @FXML
    private void onChange() {
        String o = oldPin.getText();
        String n1 = newPin.getText();
        String n2 = newPin2.getText();
        clearFields();
        CardStatus s = ctx.cardStatus().get();
        if (s != null && s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Thẻ chưa phát hành.", false);
            return;
        }
        if (!PinRules.isSixDigits(o)) {
            Ui.status(message, "PIN cũ phải gồm đúng 6 chữ số.", false);
            return;
        }
        String weak = PinRules.problem(n1, n2);
        if (weak != null) {
            Ui.status(message, weak, false);
            return;
        }
        ctx.run(() -> ctx.flows().changePin(o, n1, n2, ctx.memberSession()), pc -> {
            PinResult r = pc.result();
            switch (r.outcome()) {
                case OK -> Ui.status(message, "Đã đổi PIN. Lần sau hãy dùng PIN mới.", true);
                case WRONG -> Ui.status(message, "PIN cũ không đúng. " + r.message() + ".", false);
                case BLOCKED -> Ui.status(message, "Thẻ bị khóa, gặp thủ thư."
                        + (pc.serverWarning() == null ? "" : "\n" + pc.serverWarning()), false);
            }
        }, e -> Ui.status(message, Ui.message(e), false));
    }
}
