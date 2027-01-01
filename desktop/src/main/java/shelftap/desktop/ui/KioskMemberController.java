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
import javafx.scene.control.ButtonType;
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
import javafx.util.Duration;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.BookOffer;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.Wallet;
import shelftap.desktop.api.WalletTx;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.Profile;
import shelftap.desktop.ui.flow.CardFlows;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The member screen of a kiosk session (SPEC.md §3.3, mo-ta-bai-toan §9.3), shown after card authentication (C7) and
 * the right PIN: profile and photo from the card, wallet (balance and annual fee, QR top-up, history), fines (paid
 * from the balance after a confirmation), a borrow list scanned by book tag and confirmed with a deposit (SPEC.md §6.3), renew, and change PIN.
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
    @FXML private Label unpaidFineLabel;
    @FXML private TableView<Fine> finesTable;
    @FXML private TableColumn<Fine, String> fineAmountCol;
    @FXML private TableColumn<Fine, String> fineStatusCol;
    @FXML private TableColumn<Fine, Fine> fineActionCol;
    @FXML private Button borrowButton;
    @FXML private Button confirmButton;
    @FXML private Label cartTotalLabel;
    @FXML private TableView<BookOffer> cartTable;
    @FXML private TableColumn<BookOffer, String> cartTitleCol;
    @FXML private TableColumn<BookOffer, String> cartBarcodeCol;
    @FXML private TableColumn<BookOffer, String> cartDepositCol;
    @FXML private TableColumn<BookOffer, BookOffer> cartActionCol;
    @FXML private Button refreshButton;
    @FXML private Label actionMessage;
    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;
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

    private record Circulation(Wallet wallet, List<Loan> loans, List<Fine> fines, String summary, boolean ok) {
    }

    private record Initial(CardFlows.CardContents contents, Circulation circulation) {
    }

    public KioskMemberController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        setupLoansTable();
        setupFinesTable();
        setupCartTable();
        endedPane.setVisible(false);
        for (Button b : List.of(borrowButton, refreshButton, topupButton, historyButton)) {
            b.disableProperty().bind(ctx.busy());
        }
        ctx.busy().addListener((obs, o, b) -> {
            loansTable.refresh();
            finesTable.refresh();
        });
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (!ended && Ui.isActive(root) && ctx.memberSession().isActive()) {
                reload(null);
            }
        });
        ctx.busy().addListener((obs, o, b) -> showCartTotal());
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
                ctx.memberSession().myFines(), summary, ok);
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
        finesTable.getItems().setAll(c.fines());
        int unpaid = Ui.unpaidFineTotal(c.fines());
        unpaidFineLabel.setText("Tiền phạt chưa trả: " + Ui.vnd(unpaid));
        unpaidFineLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        unpaidFineLabel.getStyleClass().add(unpaid > 0 ? "fine-unpaid" : "fine-clear");
        showWallet(c.wallet());
        if (c.summary() != null) {
            Ui.status(actionMessage, c.summary(), c.ok());
        }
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
        cartTable.getItems().clear();
        showCartTotal();
        finesTable.getItems().clear();
        wallet = null;
        balanceLabel.setText("Số dư: –");
        feeLabel.setText("");
        unpaidFineLabel.setText("Tiền phạt chưa trả: 0 đ");
        unpaidFineLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        unpaidFineLabel.getStyleClass().add("fine-clear");
        actionMessage.setText("");
    }

    // ---- Tables ----

    private void setupLoansTable() {
        loanTitleCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().title())));
        loanBarcodeCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().barcode())));
        loanOutCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().isPending() ? "Chờ thủ thư giao" : Ui.date(cd.getValue().outAt())));
        loanDueCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().isPending()
                ? "Giữ đến " + Ui.time(cd.getValue().expiresAt()) : Ui.date(cd.getValue().dueAt())));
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
                if (empty || loan == null || loan.isPending()) {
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
                if (!empty && loan != null && !loan.isPending() && loan.dueAt() != null && loan.dueAt().isBefore(Instant.now())) {
                    getStyleClass().add("overdue-row");
                }
            }
        });
    }

    private void setupFinesTable() {
        fineAmountCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.vnd(cd.getValue().amountVnd())));
        fineStatusCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(
                cd.getValue().isUnpaid() ? "Chưa trả" : "Đã trả (" + Ui.dateTime(cd.getValue().paidAt()) + ")"));
        fineActionCol.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        fineActionCol.setCellFactory(col -> new TableCell<>() {
            private final Button payBtn = new Button("Trả bằng số dư");

            {
                payBtn.setOnAction(e -> {
                    Fine fine = getItem();
                    if (fine != null) {
                        onPayFine(fine);
                    }
                });
            }

            @Override
            protected void updateItem(Fine fine, boolean empty) {
                super.updateItem(fine, empty);
                if (empty || fine == null || !fine.isUnpaid()) {
                    setGraphic(null);
                } else {
                    payBtn.setDisable(ctx.busy().get());
                    setGraphic(payBtn);
                }
            }
        });
    }

    // ---- Actions ----

    /** Scans one book into the list; nothing is borrowed or paid until "Xác nhận mượn". */
    @FXML
    private void onBorrow() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            return tagId == null ? null : ctx.memberSession().bookOffer(tagId);
        }, this::addToCart, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void addToCart(BookOffer offer) {
        if (offer == null || ended) {
            return;
        }
        if (!offer.available()) {
            Ui.status(actionMessage, offer.title() + ": " + errorMessage(new ApiException(409, offer.reason())), false);
        } else if (cartTable.getItems().stream().anyMatch(o -> o.tagId().equals(offer.tagId()))) {
            Ui.status(actionMessage, "Sách này đã có trong danh sách: " + offer.title() + ".", false);
        } else {
            cartTable.getItems().add(offer);
            showCartTotal();
            Ui.status(actionMessage, "Đã thêm: " + offer.title() + ". Quét tiếp hoặc bấm Xác nhận mượn.", true);
        }
    }

    private long cartTotal() {
        return cartTable.getItems().stream().mapToLong(BookOffer::depositVnd).sum();
    }

    private void showCartTotal() {
        int n = cartTable.getItems().size();
        cartTotalLabel.setText(n == 0 ? "Chưa có sách nào." : n + " cuốn · tiền cọc " + Ui.vnd(cartTotal()));
        confirmButton.setDisable(n == 0 || ctx.busy().get());
    }

    @FXML
    private void onConfirmBorrow() {
        List<String> tags = cartTable.getItems().stream().map(BookOffer::tagId).toList();
        long total = cartTotal();
        long balance = wallet == null ? 0 : wallet.balanceVnd();
        if (tags.isEmpty()) {
            return;
        }
        if (balance < total) {
            Ui.status(actionMessage, "Số dư không đủ tiền cọc: cần " + Ui.vnd(total) + ", hiện có " + Ui.vnd(balance)
                    + ". Vui lòng nạp thêm hoặc bỏ bớt sách.", false);
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Mượn " + tags.size() + " cuốn và giữ cọc "
                + Ui.vnd(total) + " từ số dư?", ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle("Xác nhận");
        confirm.setHeaderText(null);
        if (showSessionDialog(confirm).filter(b -> b == ButtonType.OK).isEmpty() || ended) {
            return;
        }
        ctx.run(() -> {
            List<Loan> made = ctx.flows().signedLoanRequest(ctx.memberSession(), tags, total); // card signs the deposit
            return fetch("Đã tạo " + made.size() + " phiếu mượn. Mang sách đến quầy để thủ thư giao trong 30 phút.", true);
        }, snap -> {
            cartTable.getItems().clear();
            showCartTotal();
            applyAction(snap);
        }, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    private void setupCartTable() {
        cartTitleCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().title()));
        cartBarcodeCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().barcode()));
        cartDepositCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.vnd(cd.getValue().depositVnd())));
        cartActionCol.setCellValueFactory(cd -> new javafx.beans.property.ReadOnlyObjectWrapper<>(cd.getValue()));
        cartActionCol.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
            private final Button remove = new Button("Bỏ");

            {
                remove.getStyleClass().addAll("secondary-button", "small-button");
                remove.setOnAction(e -> {
                    cartTable.getItems().remove(getItem());
                    showCartTotal();
                });
            }

            @Override
            protected void updateItem(BookOffer offer, boolean empty) {
                super.updateItem(offer, empty);
                setGraphic(empty || offer == null ? null : remove);
            }
        });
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
        reload("Đã cập nhật số dư, danh sách mượn và tiền phạt.");
    }

    /** "Trả bằng số dư": asks first, and calls the server only after OK. */
    private void onPayFine(Fine fine) {
        long balance = wallet == null ? 0 : wallet.balanceVnd();
        if (balance < fine.amountVnd()) {
            Ui.status(actionMessage, ApiException.messageFor("INSUFFICIENT_BALANCE") + ": cần " + Ui.vnd(fine.amountVnd())
                    + ", hiện có " + Ui.vnd(balance) + ". Vui lòng nạp thêm tiền.", false);
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Trả " + Ui.vnd(fine.amountVnd())
                + " tiền phạt từ số dư (còn " + Ui.vnd(balance - fine.amountVnd()) + ")?", ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle("Xác nhận");
        confirm.setHeaderText(null);
        boolean ok = showSessionDialog(confirm).filter(b -> b == ButtonType.OK).isPresent();
        if (!ok || ended) {
            return;
        }
        ctx.run(() -> {
            Fine paid = ctx.flows().signedFinePayment(ctx.memberSession(), fine.fineId()); // card signs the payment
            return fetch("Đã trả tiền phạt " + Ui.vnd(paid.amountVnd()) + " từ số dư.", true);
        }, this::applyAction, e -> Ui.status(actionMessage, errorMessage(e), false));
    }

    @FXML
    private void onTopup() {
        if (topupDialog != null || ended) {
            return;
        }
        modalOpen++;
        topupDialog = TopupDialog.open(ctx, root.getScene().getWindow(), paid -> {
            Ui.status(actionMessage, "Đã nạp " + Ui.vnd(paid.amountVnd()) + ".", true);
            reload("Đã nạp " + Ui.vnd(paid.amountVnd()) + ".");
        }, () -> {
            topupDialog = null;
            modalOpen = Math.max(0, modalOpen - 1);
            idleSeconds = 0;
        });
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
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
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
                case "UNPAID_FINE" -> "Bạn còn tiền phạt chưa trả, hãy trả bằng số dư hoặc thanh toán tại quầy.";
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
