package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.card.Profile;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PinRules;

import java.util.List;

/**
 * Kiosk card session (mo-ta-bai-toan §9.3): on-screen keypad, VERIFY PIN; wrong shows the tries left, blocked reports
 * BLOCKED to the server and sends the member to a librarian, right shows the profile and photo. At checkpoint 1 the
 * kiosk runs inside the librarian's session, because {@code PUT /api/cards/{id}/status} needs a staff token.
 */
public class KioskSessionController {
    private final AppContext ctx;

    @FXML private Label cardInfo;
    @FXML private PasswordField pinField;
    @FXML private GridPane keypad;
    @FXML private Label message;
    @FXML private Button endButton;
    @FXML private VBox profileBox;
    @FXML private ImageView photoView;
    @FXML private Label pCode;
    @FXML private Label pName;
    @FXML private Label pDob;
    @FXML private Label pCccd;
    @FXML private Label pPhone;
    @FXML private Label pType;
    @FXML private Label pExpiry;

    private record Attempt(CardFlows.PinCheck check, CardFlows.CardContents contents) {
    }

    public KioskSessionController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.digitsOnly(pinField, PinRules.LENGTH);
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "Xóa", "0", "OK"};
        for (int i = 0; i < keys.length; i++) {
            String k = keys[i];
            Button b = new Button(k);
            b.setFocusTraversable(false);
            b.setOnAction(e -> press(k));
            if (k.equals("OK")) {
                b.disableProperty().bind(ctx.busy());
            }
            keypad.add(b, i % 3, i / 3);
        }
        endButton.disableProperty().bind(ctx.busy());
        ctx.cardStatus().addListener((obs, o, s) -> showCard(s));
        ctx.cardGeneration().addListener((obs, o, n) -> {
            clearProfile();
            pinField.clear();
            Ui.status(message, "Thẻ vừa được cắm lại: mời nhập PIN.", true);
        });
        showCard(ctx.cardStatus().get());
        clearProfile();
    }

    private void press(String key) {
        switch (key) {
            case "Xóa" -> pinField.clear();
            case "OK" -> onOk();
            default -> {
                if (pinField.getText().length() < PinRules.LENGTH) {
                    pinField.appendText(key);
                }
            }
        }
    }

    private void showCard(CardStatus s) {
        if (s == null) {
            Ui.status(cardInfo, "Mời cắm thẻ.", false);
        } else if (s.state() == CardStatus.State.BLANK) {
            Ui.status(cardInfo, "Thẻ chưa phát hành.", false);
        } else if (s.state() == CardStatus.State.BLOCKED) {
            Ui.status(cardInfo, "Thẻ bị khóa, vui lòng gặp thủ thư.", false);
        } else {
            Ui.status(cardInfo, "Thẻ " + s.cardIdHex().toUpperCase() + (s.pinOk() ? " · đã xác thực PIN"
                    : " · còn " + s.triesLeft() + " lần thử"), true);
        }
    }

    @FXML
    private void onOk() {
        String pin = pinField.getText();
        pinField.clear();
        CardStatus s = ctx.cardStatus().get();
        if (s != null && s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Thẻ chưa phát hành.", false);
            return;
        }
        if (!PinRules.isSixDigits(pin)) {
            Ui.status(message, PinRules.NOT_SIX_DIGITS, false);
            return;
        }
        clearProfile();
        ctx.run(() -> {
            CardFlows.PinCheck pc = ctx.flows().verifyPin(pin);
            return new Attempt(pc, pc.result().isOk() ? ctx.flows().readContents() : null);
        }, r -> {
            CardFlows.PinCheck pc = r.check();
            PinResult res = pc.result();
            switch (res.outcome()) {
                case OK -> {
                    Ui.status(message, "PIN đúng. Xin chào!", true);
                    showProfile(r.contents());
                }
                case WRONG -> Ui.status(message, res.message(), false);
                case BLOCKED -> Ui.status(message, "Thẻ bị khóa, gặp thủ thư."
                        + (pc.serverWarning() == null ? "" : "\n" + pc.serverWarning()), false);
            }
        }, e -> Ui.status(message, Ui.message(e), false));
    }

    private void showProfile(CardFlows.CardContents c) {
        Profile p = c.profile();
        pCode.setText(nz(p.memberCode()));
        pName.setText(nz(p.fullName()));
        pDob.setText(Ui.date(p.dateOfBirth()));
        pCccd.setText(nz(p.cccd()));
        pPhone.setText(nz(p.phone()));
        pType.setText(p.memberType() == null ? "" : CardFlows.memberTypeLabel(p.memberType().name()));
        pExpiry.setText(Ui.date(p.cardExpiry()));
        photoView.setImage(Ui.image(c.photo()));
        profileBox.setVisible(true);
    }

    private void clearProfile() {
        for (Label l : List.of(pCode, pName, pDob, pCccd, pPhone, pType, pExpiry)) {
            l.setText("");
        }
        photoView.setImage(null);
        profileBox.setVisible(false);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    @FXML
    private void onEnd() {
        pinField.clear();
        ctx.reinsertCard(() -> Ui.status(message, "Đã kết thúc phiên. Mời cắm thẻ và nhập PIN.", true));
    }
}
