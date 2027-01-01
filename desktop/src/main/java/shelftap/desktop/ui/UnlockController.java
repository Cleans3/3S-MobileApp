package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.api.LibraryApi;

/**
 * Active card lock/unlock (SET LOCK, card-spec v2 §5) and forgot-PIN reset (RESET PIN, C4) on the card in the reader.
 * Lock and unlock: any staff. Forgotten-PIN reset: role ADMIN only (card-spec v3 §5.1); the button is disabled for a
 * librarian, and the server refuses the reset challenge for them anyway.
 */
public class UnlockController {
    private final AppContext ctx;

    @FXML private Label cardIdLabel;
    @FXML private Label ownerLabel;
    @FXML private Label serverStatusLabel;
    @FXML private Label chipStatusLabel;
    @FXML private Label triesLabel;
    @FXML private Label cardInfo;
    @FXML private Button readButton;
    @FXML private Button lockButton;
    @FXML private Button unlockCardButton;
    @FXML private Label roleHint;
    @FXML private Label lockHint;
    @FXML private javafx.scene.layout.VBox resetBox;
    @FXML private Label resetPinLabel;
    @FXML private Button unlockButton;
    @FXML private Label message;

    private final javafx.beans.property.BooleanProperty canLock = new javafx.beans.property.SimpleBooleanProperty();
    private final javafx.beans.property.BooleanProperty canUnlock = new javafx.beans.property.SimpleBooleanProperty();
    private final javafx.beans.property.BooleanProperty issued = new javafx.beans.property.SimpleBooleanProperty();

    /** What the lock buttons may do for the card in the reader, and the one line that says why. */
    record LockChoice(boolean canLock, boolean canUnlock, String hint) { }

    /**
     * Only a working card can be locked; only a locked card (by staff, or by 3 wrong PINs) can be unlocked. A card
     * that is already locked is not locked again, and a working card has nothing to unlock.
     */
    static LockChoice lockChoice(CardStatus s) {
        if (s == null) {
            return new LockChoice(false, false, "Chưa có thẻ trên đầu đọc.");
        }
        if (s.state() == CardStatus.State.BLANK) {
            return new LockChoice(false, false, "Thẻ trắng chưa phát hành, không khóa hay mở được.");
        }
        if (s.locked()) {
            return new LockChoice(false, true, "Thẻ đang bị khóa. Chỉ mở khóa được; thành viên dùng lại PIN cũ.");
        }
        if (s.state() == CardStatus.State.BLOCKED) {
            return new LockChoice(false, true, "Thẻ bị khóa do sai PIN 3 lần. Mở khóa nếu thành viên nhớ PIN; quên PIN thì cấp lại PIN.");
        }
        return new LockChoice(true, false, "Thẻ đang hoạt động. Chỉ khóa được, không cần mở khóa.");
    }

    /** Card ID whose owner was last asked from the server (or is being asked); null forces a new lookup. */
    private String lookedUpCardId;

    public UnlockController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        boolean admin = ctx.api().currentStaff().map(st -> LibraryApi.ROLE_ADMIN.equals(st.role())).orElse(false);
        resetBox.setVisible(admin);
        resetBox.setManaged(admin);
        roleHint.setText(admin ? "" : "Thành viên quên PIN: nhờ quản trị viên cấp lại.");
        roleHint.setVisible(!admin);
        roleHint.setManaged(!admin);
        readButton.disableProperty().bind(ctx.busy());
        lockButton.disableProperty().bind(ctx.busy().or(canLock.not()));
        unlockCardButton.disableProperty().bind(ctx.busy().or(canUnlock.not()));
        unlockButton.disableProperty().bind(ctx.busy().or(issued.not()));
        ctx.cardStatus().addListener((obs, o, s) -> showCard(s));
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            lookedUpCardId = null;
            refreshServerInfo(ctx.cardStatus().get());
        });
        showCard(ctx.cardStatus().get());
    }

    private void showCard(CardStatus s) {
        cardInfo.setText(Ui.describe(s));
        LockChoice choice = lockChoice(s);
        canLock.set(choice.canLock());
        canUnlock.set(choice.canUnlock());
        issued.set(s != null && s.state() != CardStatus.State.BLANK);
        lockHint.setText(choice.hint());
        chipStatusLabel.getStyleClass().removeAll("chip", "chip-active", "chip-blocked", "chip-muted", "status-blocked");
        if (s == null) {
            cardIdLabel.setText("–");
            ownerLabel.setText("–");
            serverStatusLabel.setText("–");
            chipStatusLabel.setText("Không có thẻ");
            triesLabel.setText("–");
            return;
        }
        if (s.state() == CardStatus.State.BLANK) {
            cardIdLabel.setText("Thẻ trắng (chưa phát hành)");
            ownerLabel.setText("–");
            serverStatusLabel.setText("–");
            chipStatusLabel.setText("Chưa phát hành");
            chipStatusLabel.getStyleClass().addAll("chip", "chip-muted");
            triesLabel.setText("–");
            return;
        }
        String cardId = CardFlows.serverCardId(s);
        cardIdLabel.setText(cardId);
        if (s.locked()) {
            chipStatusLabel.setText("Đã khóa");
            chipStatusLabel.getStyleClass().addAll("chip", "chip-blocked", "status-blocked");
        } else if (s.state() == CardStatus.State.BLOCKED) {
            chipStatusLabel.setText("Khóa do sai PIN");
            chipStatusLabel.getStyleClass().addAll("chip", "chip-blocked", "status-blocked");
        } else {
            chipStatusLabel.setText("Hoạt động");
            chipStatusLabel.getStyleClass().addAll("chip", "chip-active");
        }
        triesLabel.setText(s.triesLeft() + " / 3");
        refreshServerInfo(s);
    }

    /**
     * Looks the card up on the server once per card ID, or again after {@code serverDataVersion} changes. It must not
     * run on every status update: {@code ctx.run} re-reads the card status afterwards, which would call this again.
     */
    private void refreshServerInfo(CardStatus s) {
        if (s == null || s.state() == CardStatus.State.BLANK) {
            return;
        }
        String cardId = CardFlows.serverCardId(s);
        if (cardId.equals(lookedUpCardId)) {
            return;
        }
        lookedUpCardId = cardId;
        ctx.run(() -> ctx.api().cardOwner(cardId), owner -> {
            ownerLabel.setText(owner.fullName());
            serverStatusLabel.setText(CardFlows.cardStatusLabel(owner.status()));
        }, e -> {
            lookedUpCardId = null; // allow a retry with "Đọc lại thẻ"
            ownerLabel.setText("Không tra cứu được từ máy chủ: " + Ui.message(e));
            serverStatusLabel.setText("–");
        });
    }

    @FXML
    private void onRead() {
        lookedUpCardId = null;
        ctx.refreshCardStatus();
    }

    @FXML
    private void onLock() {
        CardStatus s = ctx.cardStatus().get();
        if (s == null || s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Không có thẻ đã phát hành trong đầu đọc.", false);
            return;
        }
        if (!lockChoice(s).canLock()) {
            Ui.status(message, "Thẻ đã bị khóa, không khóa thêm được.", false);
            return;
        }
        String id = CardFlows.serverCardId(s);
        if (!Ui.confirm("Khóa thẻ " + id + "?")) {
            return;
        }
        Ui.status(message, "Đang khóa thẻ...", true);
        ctx.run(() -> ctx.flows().lockCard(), cardId -> {
            Ui.status(message, "Đã khóa thẻ " + cardId + ".", true);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        }, e -> {
            Ui.status(message, "Khóa thẻ thất bại: " + Ui.message(e), false);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        });
    }

    @FXML
    private void onUnlockCard() {
        CardStatus s = ctx.cardStatus().get();
        if (s == null || s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Không có thẻ đã phát hành trong đầu đọc.", false);
            return;
        }
        if (!lockChoice(s).canUnlock()) {
            Ui.status(message, "Thẻ đang hoạt động, không cần mở khóa.", false);
            return;
        }
        String id = CardFlows.serverCardId(s);
        if (!Ui.confirm("Mở khóa thẻ " + id + "? Thành viên dùng lại PIN cũ.")) {
            return;
        }
        Ui.status(message, "Đang mở khóa thẻ...", true);
        ctx.run(() -> ctx.flows().unlockCard(), cardId -> {
            Ui.status(message, "Đã mở khóa thẻ " + cardId + ".", true);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        }, e -> {
            Ui.status(message, "Mở khóa thẻ thất bại: " + Ui.message(e), false);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        });
    }

    @FXML
    private void onUnlock() {
        resetPinLabel.setText("––––––");
        CardStatus s = ctx.cardStatus().get();
        if (s == null || s.state() == CardStatus.State.BLANK) {
            Ui.status(message, "Không có thẻ đã phát hành trong đầu đọc.", false);
            return;
        }
        if (!Ui.confirm("Cấp lại PIN cho thẻ " + CardFlows.serverCardId(s)
                + "?\nĐã kiểm tra CCCD chưa? PIN cũ sẽ hết dùng được.")) {
            return;
        }
        Ui.status(message, "Đang cấp lại PIN...", true);
        ctx.run(() -> ctx.flows().resetForgottenPin(), r -> {
            resetPinLabel.setText(r.defaultPin());
            Ui.status(message, "Đã cấp PIN mới cho thẻ " + r.cardId() + ". Lần dùng tới phải đổi PIN.", true);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        }, e -> {
            Ui.status(message, "Đặt lại PIN thất bại: " + Ui.message(e), false);
            ctx.refreshCardStatus();
            ctx.serverDataChanged();
        });
    }
}
