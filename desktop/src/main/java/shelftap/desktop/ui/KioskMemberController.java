package shelftap.desktop.ui;

import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.image.ImageView;
import javafx.scene.input.InputEvent;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.Duration;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.Bills;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.Reservation;
import shelftap.desktop.api.ReturnResult;
import shelftap.desktop.api.Topup;
import shelftap.desktop.api.Wallet;
import shelftap.desktop.api.WalletTx;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.Profile;
import shelftap.desktop.ui.flow.CardFlows;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The member screen of a kiosk session (SPEC.md §3.3, mo-ta-bai-toan §9.3), shown after card authentication (C7) and
 * the right PIN: profile and photo from the card, wallet (balance and annual fee, QR top-up, history), what is owed
 * (paid from the balance, or by a top-up of exactly what is short), reservations, borrow / return / renew by book tag, and change PIN.
 *
 * <p>The session ends, ATM style, when the card is taken out, on "Kết thúc", or after {@value #IDLE_SECONDS} seconds
 * without input (mouse, key or touch on the scene); a blocked or replaced card ends it too. Ending logs the member
 * session out, wipes everything shown, says "Phiên đã kết thúc, vui lòng lấy thẻ" for 3 seconds and goes back to
 * the waiting screen.
 */
public class KioskMemberController {
    /** Seconds without user input before the session ends by itself. */
    public static final int IDLE_SECONDS = 60;
    /** Seconds before the end at which the countdown is shown. */
    private static final int WARN_SECONDS = 15;
    private static final double ENDED_MESSAGE_SECONDS = 3;

    private final AppContext ctx;

    @FXML private Node root;
    @FXML private Label idleLabel;
    @FXML private Button endButton;
    @FXML private ScrollPane sessionPane;
    @FXML private VBox endedPane;
    @FXML private Label endedLabel;
    @FXML private ImageView photoView;
    @FXML private Label pCode;
    @FXML private Label pName;
    @FXML private Label pDob;
    @FXML private Label pCccd;
    @FXML private Label pPhone;
    @FXML private Label pType;
    @FXML private Label pExpiry;
    @FXML private Label balanceLabel;
    @FXML private Label feeLabel;
    @FXML private Button topupButton;
    @FXML private Button historyButton;
    @FXML private Label dueLabel;
    @FXML private TableView<Bills.Bill> billsTable;
    @FXML private TableColumn<Bills.Bill, String> billWhatCol;
    @FXML private TableColumn<Bills.Bill, String> billAmountCol;
    @FXML private TableColumn<Bills.Bill, String> billSinceCol;
    @FXML private Button payBillsButton;
    @FXML private TableView<Reservation> reservationsTable;
    @FXML private TableColumn<Reservation, String> resTitleCol;
    @FXML private TableColumn<Reservation, String> resStatusCol;
    @FXML private TableColumn<Reservation, String> resCodeCol;
    @FXML private TableColumn<Reservation, String> resUntilCol;
    @FXML private Button borrowButton;
    @FXML private Button returnButton;
    @FXML private Button refreshButton;
    @FXML private Label actionMessage;
    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;
    @FXML private TableColumn<Loan, String> loanCodeCol;
    @FXML private TableColumn<Loan, Loan> loanActionCol;

    private final Timeline ticker = new Timeline();
    private final EventHandler<InputEvent> activity = e -> idleSeconds = 0;
    private final ChangeListener<CardStatus> cardWatcher = (obs, old, s) -> onCardStatus(s);
    private Scene watchedScene;
    private TopupDialog topupDialog;
    /** The confirmation or history dialog on screen, closed when the session ends so nothing of it stays behind. */
    private Dialog<?> openDialog;
    private int idleSeconds;
    private int modalOpen;
    private boolean ended;
    private Wallet wallet;
    private Bills bills;

    private record Circulation(Wallet wallet, List<Loan> loans, Bills bills, List<Reservation> reservations, String summary,
                               boolean ok) {
    }

    private record Initial(CardFlows.CardContents contents, Circulation circulation) {
    }

    public KioskMemberController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        setupLoansTable();
        setupBillsAndReservations();
        endedPane.setVisible(false);
        for (Button b : List.of(borrowButton, returnButton, refreshButton, topupButton, historyButton, payBillsButton)) {
            b.disableProperty().bind(ctx.busy());
        }
        ctx.busy().addListener((obs, o, b) -> {
            loansTable.refresh();
        });
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (!ended && Ui.isActive(root) && ctx.memberSession().isActive()) {
                reload(null);
            }
        });
        clearDisplay();
        ticker.getKeyFrames().add(new KeyFrame(Duration.seconds(1), e -> tick()));
        ticker.setCycleCount(Timeline.INDEFINITE);
        // Everything starts only when the screen is put on a scene, so loading the FXML alone (tests) does nothing.
        root.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) {
                begin(scene);
            }
        });
    }

    private void begin(Scene scene) {
        watchedScene = scene;
        scene.addEventFilter(InputEvent.ANY, activity);
        ctx.cardStatus().addListener(cardWatcher);
        idleSeconds = 0;
        ticker.play();
        ctx.run(() -> {
            CardFlows.CardContents contents = ctx.flows().readContents();
            return new Initial(contents, fetch(null, true));
        }, initial -> {
            if (ended) {
                return;
            }
            showProfile(initial.contents());
            showCirculation(initial.circulation());
            Ui.status(actionMessage, "PIN đúng. Xin chào!", true);
        }, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void dispose() {
        ticker.stop();
        ctx.cardStatus().removeListener(cardWatcher);
        if (watchedScene != null) {
            watchedScene.removeEventFilter(InputEvent.ANY, activity);
            watchedScene = null;
        }
    }

    // ---- Session lifetime ----

    private void tick() {
        if (ended) {
            return;
        }
        if (!Ui.isActive(root)) {
            if (root.getScene() != null) {
                dispose(); // the stage moved on without us (e.g. the librarian logged in)
            }
            return;
        }
        if (modalOpen == 0) {
            idleSeconds++;
        }
        int left = IDLE_SECONDS - idleSeconds;
        idleLabel.setText(left <= WARN_SECONDS ? "Phiên tự kết thúc sau " + Math.max(left, 0) + " giây" : "");
        if (left <= 0) {
            endSession("Hết thời gian chờ. Phiên đã kết thúc, vui lòng lấy thẻ.");
            return;
        }
        ctx.poll(ctx.card()::isPresent, present -> {
            if (!ended && !Boolean.TRUE.equals(present)) {
                endSession("Phiên đã kết thúc, vui lòng lấy thẻ");
            }
        });
    }

    private void onCardStatus(CardStatus s) {
        if (ended || s == null) {
            return;
        }
        if (s.state() == CardStatus.State.BLOCKED) {
            endSession("Thẻ đã bị khóa, vui lòng gặp thủ thư. Phiên đã kết thúc, vui lòng lấy thẻ.");
        } else if (s.state() == CardStatus.State.BLANK) {
            endSession("Thẻ đã được thay. Phiên đã kết thúc, vui lòng lấy thẻ.");
        }
    }

    @FXML
    private void onEnd() {
        endSession("Phiên đã kết thúc, vui lòng lấy thẻ");
    }

    /** Logs out, wipes the screen, shows {@code text} for 3 seconds, then goes back to the waiting screen. */
    private void endSession(String text) {
        if (ended) {
            return;
        }
        ended = true;
        dispose();
        if (topupDialog != null) {
            topupDialog.close();
            topupDialog = null;
        }
        if (openDialog != null) {
            openDialog.close();
            openDialog = null;
        }
        clearDisplay();
        sessionPane.setVisible(false);
        idleLabel.setText("");
        endedLabel.setText(text);
        endedPane.setVisible(true);
        endButton.setDisable(true);
        AtomicBoolean cardStillIn = new AtomicBoolean();
        AtomicBoolean logoutDone = new AtomicBoolean();
        ctx.runVoid(() -> {
            try {
                ctx.memberSession().logout();
            } finally {
                try {
                    ctx.card().reinsert(); // forget the verified PIN on the card
                } catch (RuntimeException ignored) {
                    // no card any more
                }
                cardStillIn.set(ctx.card().isPresent());
                logoutDone.set(true);
            }
        }, null, e -> {
        });
        PauseTransition pause = new PauseTransition(Duration.seconds(ENDED_MESSAGE_SECONDS));
        pause.setOnFinished(e -> {
            // Ask for the card to be taken out unless the logout job already saw it gone. If that job is still running
            // (slow network) cardStillIn is not known yet; the waiting screen clears the flag on its first empty read.
            ctx.setKioskNeedsRemoval(cardStillIn.get() || !logoutDone.get());
            ctx.navigator().showKioskHome();
        });
        pause.play();
    }

    // ---- Data ----

    /** Reads wallet, loans and fines of the session; runs on the worker thread. */
    private Circulation fetch(String summary, boolean ok) {
        return new Circulation(ctx.memberSession().wallet(), ctx.memberSession().myLoans(),
                ctx.memberSession().bills(), ctx.memberSession().myReservations(), summary, ok);
    }

    private void reload(String statusText) {
        ctx.run(() -> fetch(statusText, true), snap -> {
            if (ended) {
                return;
            }
            showCirculation(snap);
            if (snap.summary() != null) {
                Ui.status(actionMessage, snap.summary(), true);
            }
        }, e -> Ui.status(actionMessage, errorMessage(e), false));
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
    }

    private void showCirculation(Circulation c) {
        wallet = c.wallet();
        loansTable.getItems().setAll(c.loans());
        showBills(c.bills());
        reservationsTable.getItems().setAll(c.reservations());
        showWallet(c.wallet());
        if (c.summary() != null) {
            Ui.status(actionMessage, c.summary(), c.ok());
        }
    }

    /** "Cần thanh toán": one main button, paying from the balance or topping up exactly what is short. */
    private void showBills(Bills b) {
        bills = b;
        boolean owes = b != null && !b.items().isEmpty();
        billsTable.getItems().setAll(owes ? b.items() : List.of());
        billsTable.setVisible(owes); // the line above it already says that nothing is owed
        billsTable.setManaged(owes);
        dueLabel.setText(owes ? "Tổng cần thanh toán: " + Ui.vnd(b.totalVnd()) : "Không có khoản nào cần thanh toán.");
        dueLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        dueLabel.getStyleClass().add(owes ? "fine-unpaid" : "fine-clear");
        payBillsButton.setText(owes && b.shortfallVnd() > 0 ? "Nạp đúng " + Ui.vnd(b.shortfallVnd()) + " để trả"
                : "Trả hết từ số dư");
        payBillsButton.setVisible(owes);
        payBillsButton.setManaged(owes);
    }

    private static String billText(Bills.Bill b) {
        if ("ANNUAL_FEE".equals(b.kind())) {
            return "Phí thường niên" + (b.discountPercent() == null ? "" : " (đã giảm " + b.discountPercent() + "%)");
        }
        String kind = Ui.fineKindLabel(b.fineKind());
        String what = kind.isEmpty() ? "Tiền phạt" : "Tiền phạt: " + kind;
        return b.title() == null ? what : what + " – " + b.title();
    }

    private void showWallet(Wallet w) {
        balanceLabel.setText("Số dư: " + Ui.vnd(w.balanceVnd()));
        feeLabel.setText(Ui.feeText(w, LocalDate.now()));
        feeLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        feeLabel.getStyleClass().add(w.feeDue(LocalDate.now()) ? "fine-unpaid" : "fine-clear");
    }

    /** Wipes every personal value from the screen. */
    private void clearDisplay() {
        for (Label l : List.of(pCode, pName, pDob, pCccd, pPhone, pType, pExpiry)) {
            l.setText("");
        }
        photoView.setImage(null);
        loansTable.getItems().clear();
        showBills(null);
        reservationsTable.getItems().clear();
        wallet = null;
        balanceLabel.setText("Số dư: –");
        feeLabel.setText("");
        dueLabel.setText("");
        actionMessage.setText("");
    }

    // ---- Tables ----

    private void setupLoansTable() {
        loanTitleCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().title())));
        loanBarcodeCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().barcode())));
        loanOutCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.date(cd.getValue().outAt())));
        loanDueCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.due(cd.getValue())));
        loanCodeCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.orDash(cd.getValue().ticketCode())));
        loanActionCol.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        loanActionCol.setCellFactory(col -> new TableCell<>() {
            private final Button renewBtn = new Button("Gia hạn");

            {
                renewBtn.setOnAction(e -> {
                    Loan loan = getItem();
                    if (loan != null) {
                        onRenew(loan);
                    }
                });
            }

            @Override
            protected void updateItem(Loan loan, boolean empty) {
                super.updateItem(loan, empty);
                if (empty || loan == null) {
                    setGraphic(null);
                } else {
                    renewBtn.setDisable(ctx.busy().get() || !loan.renewable());
                    setGraphic(renewBtn);
                }
            }
        });
        loansTable.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(Loan loan, boolean empty) {
                super.updateItem(loan, empty);
                getStyleClass().remove("overdue-row");
                if (!empty && loan != null && loan.dueAt() != null && loan.dueAt().isBefore(Instant.now())) {
                    getStyleClass().add("overdue-row");
                }
            }
        });
    }

    private void setupBillsAndReservations() {
        Ui.col(billWhatCol, KioskMemberController::billText);
        Ui.col(billAmountCol, b -> Ui.vnd(b.amountVnd()));
        Ui.col(billSinceCol, b -> Ui.date(b.since()));
        Ui.col(resTitleCol, Reservation::title);
        Ui.col(resStatusCol, r -> "READY".equals(r.status()) ? "Sẵn sàng: đưa mã cho thủ thư" : "Đang chờ");
        Ui.col(resCodeCol, r -> Ui.orDash(r.ticketCode()));
        Ui.col(resUntilCol, r -> Ui.date(r.holdUntil()));
    }

    // ---- Actions ----

    @FXML
    private void onBorrow() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            Loan loan = ctx.memberSession().borrow(tagId);
            return fetch("Đã mượn: " + loan.title() + " (" + loan.barcode() + "), hạn trả " + Ui.date(loan.dueAt()) + ".", true);
        }, this::applyAction, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    @FXML
    private void onReturn() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            ReturnResult res = ctx.memberSession().returnBook(tagId);
            String msg = "Đã trả: " + res.loan().title() + " (" + res.loan().barcode() + ").";
            if (res.fine() != null) {
                msg += " Phát sinh tiền phạt quá hạn: " + Ui.vnd(res.fine().amountVnd())
                        + ". Bạn có thể trả ở mục Cần thanh toán.";
            }
            if (res.held()) {
                msg += " Sách này có bạn đọc khác đang đặt trước: vui lòng để sách ở quầy thủ thư, không xếp lên kệ.";
            }
            return fetch(msg, res.fine() == null);
        }, this::applyAction, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void onRenew(Loan loan) {
        ctx.run(() -> {
            Loan renewed = ctx.memberSession().renew(loan.loanId());
            return fetch("Đã gia hạn: " + renewed.title() + ", hạn trả mới " + Ui.date(renewed.dueAt()) + ".", true);
        }, this::applyAction, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void applyAction(Circulation snap) {
        if (snap == null || ended) {
            return;
        }
        showCirculation(snap);
        ctx.serverDataChanged();
    }

    @FXML
    private void onRefresh() {
        reload("Đã cập nhật số dư, sách mượn, đặt trước và các khoản cần thanh toán.");
    }

    /** The one button under the bills: pay them all from the balance, or top up exactly what is short. */
    @FXML
    private void onPayBills() {
        Bills due = bills;
        if (due == null || due.items().isEmpty() || ended) {
            return;
        }
        if (due.shortfallVnd() > 0) {
            openTopup(true);
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Trả " + Ui.vnd(due.totalVnd())
                + " từ số dư (còn " + Ui.vnd(due.balanceVnd() - due.totalVnd()) + ")?", Ui.OK, Ui.CANCEL);
        confirm.setTitle("Xác nhận");
        confirm.setHeaderText(null);
        boolean ok = showSessionDialog(confirm).filter(b -> b == Ui.OK).isPresent();
        if (!ok || ended) {
            return;
        }
        ctx.run(() -> {
            ctx.memberSession().payBills();
            return fetch("Đã trả " + Ui.vnd(due.totalVnd()) + " từ số dư.", true);
        }, this::applyAction, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    @FXML
    private void onTopup() {
        openTopup(false);
    }

    private void openTopup(boolean settle) {
        if (topupDialog != null || ended) {
            return;
        }
        modalOpen++;
        Consumer<Topup> onPaid = paid -> {
            Ui.status(actionMessage, "Đã nạp " + Ui.vnd(paid.amountVnd()) + ".", true);
            reload("Đã nạp " + Ui.vnd(paid.amountVnd()) + ".");
        };
        Runnable onClosed = () -> {
            topupDialog = null;
            modalOpen = Math.max(0, modalOpen - 1);
            idleSeconds = 0;
        };
        Window owner = root.getScene().getWindow();
        topupDialog = settle ? TopupDialog.openSettle(ctx, owner, onPaid, onClosed)
                : TopupDialog.open(ctx, owner, onPaid, onClosed);
    }

    @FXML
    private void onHistory() {
        ctx.run(() -> ctx.memberSession().wallet(), w -> {
            if (ended) {
                return;
            }
            wallet = w;
            showWallet(w);
            showHistory(w);
        }, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void showHistory(Wallet w) {
        TableView<WalletTx> table = new TableView<>();
        table.setPrefWidth(640);
        table.setPrefHeight(380);
        TableColumn<WalletTx, String> at = new TableColumn<>("Thời gian");
        at.setPrefWidth(150);
        at.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.dateTime(cd.getValue().at())));
        TableColumn<WalletTx, String> kind = new TableColumn<>("Loại");
        kind.setPrefWidth(160);
        kind.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.walletKindLabel(cd.getValue().kind())));
        TableColumn<WalletTx, String> amount = new TableColumn<>("Số tiền");
        amount.setPrefWidth(150);
        amount.setCellValueFactory(cd -> new ReadOnlyStringWrapper(
                (cd.getValue().amountVnd() > 0 ? "+" : "") + Ui.vnd(cd.getValue().amountVnd())));
        TableColumn<WalletTx, String> after = new TableColumn<>("Số dư sau");
        after.setPrefWidth(150);
        after.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.vnd(cd.getValue().balanceAfter())));
        table.getColumns().addAll(List.of(at, kind, amount, after));
        table.getItems().setAll(w.transactions());
        table.setPlaceholder(new Label("Chưa có giao dịch."));

        Dialog<Void> dialog = new Dialog<>();
        dialog.setTitle("Lịch sử giao dịch");
        dialog.setHeaderText("20 giao dịch gần nhất (số dư hiện tại " + Ui.vnd(w.balanceVnd()) + ")");
        dialog.initOwner(root.getScene().getWindow());
        dialog.getDialogPane().setContent(table);
        dialog.getDialogPane().getButtonTypes().add(Ui.CLOSE);
        showSessionDialog(dialog);
    }

    /**
     * Shows a dialog of this session and waits. Input on it counts as activity, so the 60 s idle timer keeps running
     * (it does not pause while a dialog is open), and {@link #endSession} closes it.
     */
    private <R> java.util.Optional<R> showSessionDialog(Dialog<R> dialog) {
        if (root.getScene() != null && dialog.getOwner() == null) {
            dialog.initOwner(root.getScene().getWindow());
        }
        dialog.getDialogPane().addEventFilter(InputEvent.ANY, activity);
        openDialog = dialog;
        idleSeconds = 0;
        try {
            return dialog.showAndWait();
        } finally {
            if (openDialog == dialog) {
                openDialog = null;
            }
            idleSeconds = 0;
        }
    }

    // ---- Messages ----

    /** Kiosk wording of a failure; the common codes carry their Vietnamese text in {@link ApiException}. */
    static String errorMessage(Throwable t) {
        if (t instanceof ApiException e) {
            return switch (e.code()) {
                case "COPY_NOT_AVAILABLE" -> "Bản sách này không sẵn sàng để mượn (đang được mượn hoặc đã thanh lý).";
                case "LOAN_LIMIT_REACHED" -> "Bạn đã mượn đủ số sách tối đa cho phép.";
                case "UNPAID_FINE" -> "Bạn còn tiền phạt chưa trả, hãy trả ở mục Cần thanh toán hoặc tại quầy.";
                case "OVERDUE_LOAN" -> "Bạn đang giữ sách quá hạn. Hãy trả sách đó trước rồi mượn tiếp.";
                case "MEMBERSHIP_FEE_DUE" -> "Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách";
                case "INSUFFICIENT_BALANCE" -> "Số dư không đủ";
                case "RESERVED_BY_OTHER" -> "Bản sách đang được giữ cho người đặt trước khác.";
                case "RENEWAL_NOT_ALLOWED" -> "Không thể gia hạn (đã hết lượt gia hạn, quá hạn hoặc có người đặt trước).";
                case "NOT_FOUND" -> "Không tìm thấy bản sách hoặc lượt mượn tương ứng với thẻ tag này.";
                default -> e.getMessage();
            };
        }
        return Ui.message(t);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
