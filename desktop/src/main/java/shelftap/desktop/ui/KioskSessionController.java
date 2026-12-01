package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.ReturnResult;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.card.Profile;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PinRules;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Kiosk card session (SPEC.md §3.3, mo-ta-bai-toan §9.3):
 * <ol>
 *   <li>Read card status (C8).</li>
 *   <li>Authenticate card with the server via RSA challenge-response (C7). Failure shows
 *       "Thẻ không hợp lệ hoặc đã bị thu hồi, gặp thủ thư." and never asks for PIN.</li>
 *   <li>Verify PIN (C2) with the on-screen keypad; 3 wrong tries block the card and report BLOCKED.</li>
 *   <li>Show profile &amp; photo (C5/C10), current loans (overdue rows in red, Renew button), unpaid fines
 *       ("Tiền phạt chưa trả: X đ", never a stored balance), and Borrow / Return by book tag.</li>
 * </ol>
 * Ending the session, removing or reinserting the card always logs out {@link shelftap.desktop.api.MemberSession}
 * and clears the tables.
 */
public class KioskSessionController {
    private final AppContext ctx;

    @FXML private Label cardInfo;
    @FXML private Button authButton;
    @FXML private PasswordField pinField;
    @FXML private GridPane keypad;
    @FXML private Label message;
    @FXML private Button endButton;
    @FXML private ScrollPane sessionPane;
    @FXML private VBox profileBox;
    @FXML private ImageView photoView;
    @FXML private Label pCode;
    @FXML private Label pName;
    @FXML private Label pDob;
    @FXML private Label pCccd;
    @FXML private Label pPhone;
    @FXML private Label pType;
    @FXML private Label pExpiry;
    @FXML private Label unpaidFineLabel;
    @FXML private Button borrowButton;
    @FXML private Button returnButton;
    @FXML private Button refreshButton;
    @FXML private Label actionMessage;
    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;
    @FXML private TableColumn<Loan, Loan> loanActionCol;

    private final List<Button> keypadButtons = new ArrayList<>();
    private boolean cardAuthenticated;
    private boolean sessionOpen;

    private record PinAttempt(CardFlows.PinCheck check, CardFlows.CardContents contents,
                              List<Loan> loans, List<Fine> fines) {
    }

    private record CirculationSnapshot(List<Loan> loans, List<Fine> fines, String summary, boolean ok) {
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
            keypadButtons.add(b);
            keypad.add(b, i % 3, i / 3);
        }

        setupLoansTable();

        endButton.disableProperty().bind(ctx.busy());
        ctx.busy().addListener((obs, o, b) -> updateControls());
        ctx.cardStatus().addListener((obs, o, s) -> showCard(s));
        ctx.cardGeneration().addListener((obs, o, n) -> {
            resetSession("Thẻ vừa được rút / cắm lại: bấm \"Bắt đầu phiên (xác thực thẻ)\".");
        });
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (sessionOpen && ctx.memberSession().isActive() && sessionPane.getScene() != null) {
                reloadCirculation(null);
            }
        });

        showCard(ctx.cardStatus().get());
        resetSession("Cắm thẻ rồi bấm \"Bắt đầu phiên (xác thực thẻ)\".");
    }

    private void setupLoansTable() {
        loanTitleCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().title())));
        loanBarcodeCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(nz(cd.getValue().barcode())));
        loanOutCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.date(cd.getValue().outAt())));
        loanDueCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.date(cd.getValue().dueAt())));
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

    private void updateControls() {
        boolean busy = ctx.busy().get();
        authButton.setDisable(busy || cardAuthenticated);
        boolean pinEnabled = !busy && cardAuthenticated && !sessionOpen;
        pinField.setDisable(!pinEnabled);
        for (Button b : keypadButtons) {
            b.setDisable(!pinEnabled);
        }
        boolean actionsEnabled = !busy && sessionOpen && ctx.memberSession().isActive();
        borrowButton.setDisable(!actionsEnabled);
        returnButton.setDisable(!actionsEnabled);
        refreshButton.setDisable(!actionsEnabled);
        loansTable.refresh();
    }

    private void press(String key) {
        if (!cardAuthenticated || sessionOpen) {
            return;
        }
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
            Ui.status(cardInfo, "Thẻ " + s.cardIdHex().toUpperCase()
                    + (cardAuthenticated ? " · đã xác thực C7" : " · chưa xác thực thẻ")
                    + (s.pinOk() ? " · đã xác thực PIN" : " · còn " + s.triesLeft() + " lần thử"), true);
        }
    }

    /** Steps 1–2 (SPEC.md §3.3): C8 status + C7 RSA challenge-response via server. */
    @FXML
    private void onAuthenticate() {
        resetSession("");
        ctx.run(() -> ctx.flows().authenticateCard(ctx.memberSession()), cardId -> {
            cardAuthenticated = true;
            showCard(ctx.cardStatus().get());
            Ui.status(message, "Xác thực thẻ " + cardId + " thành công. Mời nhập PIN.", true);
            updateControls();
            pinField.requestFocus();
        }, e -> {
            cardAuthenticated = false;
            sessionOpen = false;
            showCard(ctx.cardStatus().get());
            Ui.status(message, Ui.message(e), false);
            updateControls();
        });
    }

    /** Steps 3–4 (SPEC.md §3.3): VERIFY PIN, then read C5 profile, C10 photo, loans and fines. */
    @FXML
    private void onOk() {
        if (!cardAuthenticated) {
            Ui.status(message, "Cần xác thực thẻ trước khi nhập PIN.", false);
            return;
        }
        String pin = pinField.getText();
        pinField.clear();
        if (!PinRules.isSixDigits(pin)) {
            Ui.status(message, PinRules.NOT_SIX_DIGITS, false);
            return;
        }
        clearSessionDisplay();
        ctx.run(() -> {
            CardFlows.PinCheck pc = ctx.flows().verifyPin(pin);
            if (pc.result().outcome() == PinResult.Outcome.BLOCKED) {
                ctx.memberSession().logout();
                return new PinAttempt(pc, null, List.of(), List.of());
            }
            if (!pc.result().isOk()) {
                return new PinAttempt(pc, null, List.of(), List.of());
            }
            CardFlows.CardContents contents = ctx.flows().readContents();
            List<Loan> loans = ctx.memberSession().myLoans();
            List<Fine> fines = ctx.memberSession().myFines();
            return new PinAttempt(pc, contents, loans, fines);
        }, r -> {
            CardFlows.PinCheck pc = r.check();
            PinResult res = pc.result();
            switch (res.outcome()) {
                case OK -> {
                    sessionOpen = true;
                    Ui.status(message, "PIN đúng. Xin chào!", true);
                    showProfile(r.contents());
                    showCirculation(r.loans(), r.fines());
                    updateControls();
                }
                case WRONG -> {
                    Ui.status(message, res.message(), false);
                    updateControls();
                }
                case BLOCKED -> {
                    cardAuthenticated = false;
                    sessionOpen = false;
                    Ui.status(message, "Thẻ bị khóa, gặp thủ thư."
                            + (pc.serverWarning() == null ? "" : "\n" + pc.serverWarning()), false);
                    updateControls();
                }
            }
        }, e -> {
            Ui.status(message, kioskErrorMessage(e), false);
            updateControls();
        });
    }

    @FXML
    private void onBorrow() {
        if (!sessionOpen) {
            return;
        }
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            Loan loan = ctx.memberSession().borrow(tagId);
            List<Loan> loans = ctx.memberSession().myLoans();
            List<Fine> fines = ctx.memberSession().myFines();
            return new CirculationSnapshot(loans, fines,
                    "Đã mượn: " + loan.title() + " (" + loan.barcode() + "), hạn trả " + Ui.date(loan.dueAt()) + ".", true);
        }, snap -> {
            if (snap == null) {
                return;
            }
            showCirculation(snap.loans(), snap.fines());
            Ui.status(actionMessage, snap.summary(), snap.ok());
            ctx.serverDataChanged();
        }, e -> Ui.status(actionMessage, kioskErrorMessage(e), false));
    }

    @FXML
    private void onReturn() {
        if (!sessionOpen) {
            return;
        }
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            ReturnResult res = ctx.memberSession().returnBook(tagId);
            List<Loan> loans = ctx.memberSession().myLoans();
            List<Fine> fines = ctx.memberSession().myFines();
            String msg = "Đã trả: " + res.loan().title() + " (" + res.loan().barcode() + ").";
            if (res.fine() != null) {
                msg += " Phát sinh tiền phạt quá hạn: " + Ui.vnd(res.fine().amountVnd())
                        + ". Vui lòng thanh toán tại quầy.";
            }
            return new CirculationSnapshot(loans, fines, msg, res.fine() == null);
        }, snap -> {
            if (snap == null) {
                return;
            }
            showCirculation(snap.loans(), snap.fines());
            Ui.status(actionMessage, snap.summary(), snap.ok());
            ctx.serverDataChanged();
        }, e -> Ui.status(actionMessage, kioskErrorMessage(e), false));
    }

    private void onRenew(Loan loan) {
        if (!sessionOpen) {
            return;
        }
        ctx.run(() -> {
            Loan renewed = ctx.memberSession().renew(loan.loanId());
            List<Loan> loans = ctx.memberSession().myLoans();
            List<Fine> fines = ctx.memberSession().myFines();
            return new CirculationSnapshot(loans, fines,
                    "Đã gia hạn: " + renewed.title() + ", hạn trả mới " + Ui.date(renewed.dueAt()) + ".", true);
        }, snap -> {
            showCirculation(snap.loans(), snap.fines());
            Ui.status(actionMessage, snap.summary(), snap.ok());
            ctx.serverDataChanged();
        }, e -> Ui.status(actionMessage, kioskErrorMessage(e), false));
    }

    @FXML
    private void onRefresh() {
        if (sessionOpen) {
            reloadCirculation("Đã cập nhật danh sách mượn và tiền phạt.");
        }
    }

    private void reloadCirculation(String statusText) {
        ctx.run(() -> new CirculationSnapshot(ctx.memberSession().myLoans(), ctx.memberSession().myFines(), statusText, true),
                snap -> {
                    showCirculation(snap.loans(), snap.fines());
                    if (snap.summary() != null) {
                        Ui.status(actionMessage, snap.summary(), true);
                    }
                },
                e -> Ui.status(actionMessage, kioskErrorMessage(e), false));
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
        sessionPane.setVisible(true);
    }

    private void showCirculation(List<Loan> loans, List<Fine> fines) {
        loansTable.getItems().setAll(loans);
        int unpaid = Ui.unpaidFineTotal(fines);
        unpaidFineLabel.setText("Tiền phạt chưa trả: " + Ui.vnd(unpaid));
        unpaidFineLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        unpaidFineLabel.getStyleClass().add(unpaid > 0 ? "fine-unpaid" : "fine-clear");
    }

    private void resetSession(String msg) {
        cardAuthenticated = false;
        sessionOpen = false;
        pinField.clear();
        clearSessionDisplay();
        if (msg != null && !msg.isEmpty()) {
            Ui.status(message, msg, true);
        } else {
            message.setText("");
        }
        updateControls();
    }

    private void clearSessionDisplay() {
        for (Label l : List.of(pCode, pName, pDob, pCccd, pPhone, pType, pExpiry)) {
            l.setText("");
        }
        photoView.setImage(null);
        loansTable.getItems().clear();
        unpaidFineLabel.setText("Tiền phạt chưa trả: 0 đ");
        unpaidFineLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        unpaidFineLabel.getStyleClass().add("fine-clear");
        actionMessage.setText("");
        sessionPane.setVisible(false);
    }

    @FXML
    private void onEnd() {
        pinField.clear();
        ctx.reinsertCard(() -> resetSession("Đã kết thúc phiên. Mời cắm thẻ và bấm \"Bắt đầu phiên (xác thực thẻ)\"."));
    }

    static String kioskErrorMessage(Throwable t) {
        if (t instanceof ApiException e) {
            return switch (e.code()) {
                case "COPY_NOT_AVAILABLE" -> "Bản sách này không sẵn sàng để mượn (đang được mượn hoặc đã thanh lý).";
                case "LOAN_LIMIT_REACHED" -> "Bạn đã mượn đủ số sách tối đa cho phép.";
                case "UNPAID_FINE" -> "Bạn còn tiền phạt chưa trả, vui lòng thanh toán tại quầy.";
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
