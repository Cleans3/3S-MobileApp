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
 * status (C8), authenticates the card with the server (C7) and shows the PIN keypad:
 * <ul>
 *   <li>blank card: "Thẻ chưa phát hành"; blocked card or a failed C7: the message, and no PIN is asked;</li>
 *   <li>right PIN: the member screen; wrong PIN: the tries left; the third wrong PIN blocks the card and reports it
 *       through {@code POST /api/me/card/blocked}, so no librarian has to be logged in.</li>
 * </ul>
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
        /** Default PIN accepted (card-spec v3 §3): waiting for the new PIN. */
        NEW_PIN,
        /** Waiting for the new PIN a second time. */
        NEW_PIN_REPEAT,
        /** Something went wrong or the PIN was refused for good: wait until the card is taken out. */
        WAIT_REMOVAL
    }

    private static final String PROMPT = "Mời đặt thẻ thư viện vào đầu đọc";

    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Button librarianButton;
    @FXML private Label prompt;
    @FXML private Label message;
    @FXML private VBox pinBox;
    @FXML private PasswordField pinField;
    @FXML private GridPane keypad;

    private final List<Button> keypadButtons = new ArrayList<>();
    private final Timeline ticker = new Timeline();
    private State state = State.IDLE;
    private int pinIdle;
    /** The default PIN just verified and the first entry of the new one, held only during the forced change. */
    private String defaultPin;
    private String newPin;

    private record PinStep(CardFlows.PinCheck check, boolean mustChange) {
    }

    private record CardCheck(CardStatus status, String cardId) {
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
        librarianButton.disableProperty().bind(ctx.busy());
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
        if ((state == State.PIN || state == State.NEW_PIN || state == State.NEW_PIN_REPEAT) && ++pinIdle >= PIN_IDLE_SECONDS) {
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
        forgetPins();
        pinField.clear();
        pinBox.setVisible(false);
        pinBox.setManaged(false);
        prompt.setText(PROMPT);
        message.setText("");
    }

    /** Steps 1 and 2 (SPEC.md §3.3): C8 status, then C7 challenge-response with the server. */
    private void startCard() {
        state = State.CHECKING;
        Ui.status(message, "Đang đọc thẻ...", true);
        ctx.run(() -> {
            CardStatus status = ctx.card().status();
            if (status.locked() || status.state() != CardStatus.State.ACTIVE) {
                return new CardCheck(status, null);
            }
            return new CardCheck(status, ctx.flows().authenticateCard(ctx.memberSession()));
        }, check -> {
            if (state != State.CHECKING) {
                return;
            }
            if (check.status().locked() || check.status().state() == CardStatus.State.BLOCKED) {
                fail(CardFlows.CARD_LOCKED_MESSAGE);
            } else if (check.status().state() == CardStatus.State.BLANK) {
                fail("Thẻ chưa phát hành. Vui lòng gặp thủ thư.");
            } else {
                askPin();
            }
        }, e -> {
            if (state == State.CHECKING) {
                Throwable cause = e.getCause();
                if (cause instanceof shelftap.desktop.api.ApiException ae && "CARD_NOT_ACTIVE".equals(ae.code())) {
                    // The server answers CARD_NOT_ACTIVE for BLOCKED, LOST and REVOKED alike.
                    fail(CardFlows.CARD_NOT_ACTIVE_MESSAGE);
                } else {
                    fail(Ui.message(e));
                }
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

    private void forgetPins() {
        defaultPin = null;
        newPin = null;
    }

    private void fail(String text) {
        state = State.WAIT_REMOVAL;
        forgetPins();
        pinField.clear();
        pinBox.setVisible(false);
        pinBox.setManaged(false);
        prompt.setText(PROMPT);
        Ui.status(message, text, false);
        ctx.runVoid(() -> ctx.memberSession().logout(), null, e -> {
        });
    }

    private void press(String key) {
        if (state != State.PIN && state != State.NEW_PIN && state != State.NEW_PIN_REPEAT) {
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
        if (state == State.NEW_PIN || state == State.NEW_PIN_REPEAT) {
            onNewPinOk();
            return;
        }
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
            return new PinStep(pc, pc.result().isOk() && ctx.flows().mustChangePin());
        }, step -> {
            CardFlows.PinCheck pc = step.check();
            PinResult res = pc.result();
            switch (res.outcome()) {
                case OK -> {
                    if (step.mustChange()) {
                        askNewPin(pin);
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

    /** The card still has its default PIN (first use, or after an admin reset): the member must choose a new one. */
    private void askNewPin(String verifiedDefault) {
        defaultPin = verifiedDefault;
        newPin = null;
        state = State.NEW_PIN;
        pinIdle = 0;
        prompt.setText("Đặt PIN mới");
        Ui.status(message, "Thẻ đang dùng PIN mặc định. Lần đầu sử dụng, mời đặt PIN mới 6 chữ số "
                + "(không dùng 6 số giống nhau hoặc dãy liên tiếp).", true);
        pinField.clear();
        pinField.requestFocus();
    }

    private void onNewPinOk() {
        String entry = pinField.getText();
        pinField.clear();
        if (state == State.NEW_PIN) {
            String weak = PinRules.problem(entry);
            if (weak == null && entry.equals(defaultPin)) {
                weak = "PIN mới phải khác PIN mặc định.";
            }
            if (weak != null) {
                Ui.status(message, weak, false);
                return;
            }
            newPin = entry;
            state = State.NEW_PIN_REPEAT;
            prompt.setText("Nhập lại PIN mới");
            Ui.status(message, "Mời nhập lại PIN mới để xác nhận.", true);
            return;
        }
        if (!entry.equals(newPin)) {
            newPin = null;
            state = State.NEW_PIN;
            prompt.setText("Đặt PIN mới");
            Ui.status(message, PinRules.MISMATCH + " Mời đặt lại PIN mới.", false);
            return;
        }
        String old = defaultPin;
        String chosen = newPin;
        forgetPins();
        state = State.CHECKING;
        ctx.run(() -> ctx.flows().changePin(old, chosen, chosen, ctx.memberSession()), pc -> {
            switch (pc.result().outcome()) {
                case OK -> {
                    state = State.IDLE;
                    ticker.stop();
                    ctx.navigator().showKioskMember();
                }
                case WRONG, BLOCKED -> fail("Không đổi được PIN: " + pc.result().message() + ". Vui lòng gặp thủ thư."
                        + (pc.serverWarning() == null ? "" : "\n" + pc.serverWarning()));
            }
        }, e -> fail("Không đổi được PIN: " + Ui.message(e)));
    }

    @FXML
    private void onLibrarianLogin() {
        ticker.stop();
        pinField.clear();
        ctx.runVoid(() -> ctx.memberSession().logout(), () -> ctx.navigator().showLogin(), e -> ctx.navigator().showLogin());
    }
}
