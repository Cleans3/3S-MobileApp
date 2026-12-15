package shelftap.desktop.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PinRules;

import java.util.ArrayList;
import java.util.List;

/**
 * The waiting screen of the kiosk, like an ATM: "Mời đặt thẻ thư viện vào đầu đọc". Once a second it asks the reader
 * whether a card is there (on the worker thread, skipped while another job runs). When a card appears it reads the
 * status (C8), has the server confirm the card is ACTIVE (a C7 challenge; no session yet, because the server refuses a plain
 * card login from the kiosk) and shows the PIN keypad:
 * <ul>
 *   <li>blank card: "Thẻ chưa phát hành"; blocked card or a failed C7: the message, and no PIN is asked;</li>
 *   <li>right PIN: the member screen; wrong PIN: the tries left; the third wrong PIN blocks the card and reports it
 *       through {@code POST /api/cards/{cardId}/blocked} with the card's own signature, so neither a session nor a librarian
 *       is needed.</li>
 * </ul>
 * After the right PIN the card signs a fresh server nonce with AUTHENTICATE_PIN and the member session starts with the
 * {@code CARD_PIN} login (S2); a card without that command shows a clear error. There is no librarian login on this
 * screen (S13): librarians use a machine started with {@code SHELFTAP_MODE=desk}.
 * After an error the card must be taken out before the next one is read. The PIN is never sent to the server.
 */
public class KioskHomeController {
    /** Seconds without a key press on the PIN pad before the kiosk gives up and asks to take the card out. */
    static final int PIN_IDLE_SECONDS = 60;

    private enum State {
        /** No card (or a card that must be taken out first). */
        IDLE,
        /** Reading status and authenticating the card with the server. */
        CHECKING,
        /** Card authenticated, waiting for the PIN. */
        PIN,
        /** Something went wrong or the PIN was refused for good: wait until the card is taken out. */
        WAIT_REMOVAL
    }

    private static final String PROMPT = "Mời đặt thẻ thư viện vào đầu đọc";

    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Label prompt;
    @FXML private Label message;
    @FXML private VBox pinBox;
    @FXML private PasswordField pinField;
    @FXML private GridPane keypad;

    private final List<Button> keypadButtons = new ArrayList<>();
    private final Timeline ticker = new Timeline();
    private State state = State.IDLE;
    private int pinIdle;

    private record CardCheck(CardStatus status, String cardId) {
    }

    /** A PIN try; {@code authError} is set when the PIN was right but the PIN-bound server login failed. */
    private record PinStep(CardFlows.PinCheck check, String authError) {
    }

    public KioskHomeController(AppContext ctx) {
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
            keypadButtons.add(b);
            keypad.add(b, i % 3, i / 3);
        }
        ticker.getKeyFrames().add(new KeyFrame(Duration.seconds(1), e -> tick()));
        ticker.setCycleCount(Timeline.INDEFINITE);
        // Start polling only while on a scene, so loading the FXML alone (tests) starts nothing.
        root.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) {
                ticker.play();
            } else {
                ticker.stop();
            }
        });
        showIdle();
    }

    private void tick() {
        if (!Ui.isActive(root)) {
            if (root.getScene() != null) {
                ticker.stop(); // the stage moved on to another screen
            }
            return;
        }
        if (state == State.PIN && ++pinIdle >= PIN_IDLE_SECONDS) {
            fail("Hết thời gian nhập PIN. Vui lòng lấy thẻ ra.");
            return;
        }
        if (state == State.CHECKING) {
            return;
        }
        ctx.poll(ctx.card()::isPresent, present -> onPresence(Boolean.TRUE.equals(present)));
    }

    private void onPresence(boolean present) {
        if (!Ui.isActive(root)) {
            return;
        }
        if (!present) {
            ctx.setKioskNeedsRemoval(false);
            if (state != State.IDLE) {
                endAttempt();
            }
            return;
        }
        if (state == State.IDLE && !ctx.kioskNeedsRemoval()) {
            startCard();
        } else if (state == State.IDLE) {
            Ui.status(message, "Vui lòng lấy thẻ ra khỏi đầu đọc rồi đặt lại.", false);
        }
    }

    /** Card taken out: drop everything of the attempt, including the server session. */
    private void endAttempt() {
        ctx.runVoid(() -> ctx.memberSession().logout(), null, e -> {
        });
        showIdle();
    }

    private void showIdle() {
        state = State.IDLE;
        pinIdle = 0;
        pinField.clear();
        pinBox.setVisible(false);
        pinBox.setManaged(false);
        prompt.setText(PROMPT);
        message.setText("");
    }

    /** Step 1 (SPEC.md §3.3): C8 status, then the server's check that the card is ACTIVE. */
    private void startCard() {
        state = State.CHECKING;
        Ui.status(message, "Đang đọc thẻ...", true);
        ctx.run(() -> {
            CardStatus status = ctx.card().status();
            if (status.state() != CardStatus.State.ACTIVE) {
                return new CardCheck(status, null);
            }
            return new CardCheck(status, ctx.flows().checkCard(ctx.memberSession()));
        }, check -> {
            if (state != State.CHECKING) {
                return;
            }
            switch (check.status().state()) {
                case BLANK -> fail("Thẻ chưa phát hành. Vui lòng gặp thủ thư.");
                case BLOCKED -> fail("Thẻ bị khóa, vui lòng gặp thủ thư.");
                case ACTIVE -> askPin();
            }
        }, e -> {
            if (state == State.CHECKING) {
                fail(Ui.message(e));
            }
        });
    }

    private void askPin() {
        state = State.PIN;
        pinIdle = 0;
        prompt.setText("Nhập mã PIN");
        Ui.status(message, "Thẻ hợp lệ. Mời nhập PIN 6 chữ số.", true);
        pinBox.setVisible(true);
        pinBox.setManaged(true);
        pinField.clear();
        pinField.requestFocus();
    }

    private void fail(String text) {
        state = State.WAIT_REMOVAL;
        pinField.clear();
        pinBox.setVisible(false);
        pinBox.setManaged(false);
        prompt.setText(PROMPT);
        Ui.status(message, text, false);
        ctx.runVoid(() -> ctx.memberSession().logout(), null, e -> {
        });
    }

    private void press(String key) {
        if (state != State.PIN) {
            return;
        }
        pinIdle = 0;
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

    /** Steps 3 (SPEC.md §3.3): VERIFY PIN on the card; the PIN goes to the card only. */
    @FXML
    private void onOk() {
        if (state != State.PIN) {
            return;
        }
        String pin = pinField.getText();
        pinField.clear();
        if (!PinRules.isSixDigits(pin)) {
            Ui.status(message, PinRules.NOT_SIX_DIGITS, false);
            return;
        }
        state = State.CHECKING;
        ctx.run(() -> {
            CardFlows.PinCheck pc = ctx.flows().verifyPin(pin, ctx.memberSession());
            if (pc.result().outcome() == PinResult.Outcome.BLOCKED) {
                ctx.memberSession().logout();
            }
            String authError = null;
            if (pc.result().outcome() == PinResult.Outcome.OK) {
                // S2: the server only gives the money token to a login the card signed after VERIFY PIN.
                try {
                    ctx.flows().authenticateWithPin(ctx.memberSession());
                } catch (RuntimeException e) {
                    authError = Ui.message(e);
                }
            }
            return new PinStep(pc, authError);
        }, step -> {
            CardFlows.PinCheck pc = step.check();
            PinResult res = pc.result();
            switch (res.outcome()) {
                case OK -> {
                    if (step.authError() != null) {
                        fail(step.authError() + " Vui lòng lấy thẻ ra.");
                        return;
                    }
                    state = State.IDLE;
                    ticker.stop();
                    ctx.navigator().showKioskMember();
                }
                case WRONG -> {
                    state = State.PIN;
                    pinIdle = 0;
                    Ui.status(message, res.message(), false);
                }
                case BLOCKED -> fail("Thẻ bị khóa vì nhập sai PIN 3 lần, vui lòng gặp thủ thư."
                        + (pc.serverWarning() == null ? "" : "\n" + pc.serverWarning()));
            }
        }, e -> {
            state = State.PIN;
            Ui.status(message, Ui.message(e), false);
        });
    }
}
