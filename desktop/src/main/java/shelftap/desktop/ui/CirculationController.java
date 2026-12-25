package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.HoldRow;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.api.ResolveResult;
import shelftap.desktop.api.ReturnResult;
import shelftap.desktop.api.Ticket;
import shelftap.desktop.api.Wallet;

import java.time.Instant;
import java.util.List;
import java.util.function.Function;

/**
 * Librarian desk circulation screen ("Mượn / trả"):
 * <ul>
 *   <li>Checkout: pick a member (via the same search box as Members or via shared selection), scan a book tag, call
 *       {@code POST /api/desk/loans}.</li>
 *   <li>Return: scan a book tag, call {@code POST /api/desk/returns}, display the returned loan and any overdue fine
 *       with a one-click "Ghi nhận đã thu" action.</li>
 * </ul>
 */
public class CirculationController {
    private final AppContext ctx;

    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private TableView<MemberSummary> memberTable;
    @FXML private TableColumn<MemberSummary, String> nameCol;
    @FXML private TableColumn<MemberSummary, String> emailCol;
    @FXML private TableColumn<MemberSummary, String> cccdCol;
    @FXML private TableColumn<MemberSummary, String> statusCol;
    @FXML private Label searchMessage;

    @FXML private Label selectedMemberLabel;
    @FXML private Label fineTotalLabel;
    @FXML private Button checkoutButton;
    @FXML private Label checkoutMessage;

    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;
    @FXML private TableColumn<Loan, String> loanCodeCol;
    @FXML private Button lossButton;
    @FXML private TableView<Ticket> readyTable;
    @FXML private TableColumn<Ticket, String> readyCodeCol;
    @FXML private TableColumn<Ticket, String> readyTitleCol;
    @FXML private TableColumn<Ticket, String> readyBarcodeCol;
    @FXML private TableColumn<Ticket, String> readyUntilCol;
    @FXML private Button handOverButton;
    @FXML private Label loanMessage;

    @FXML private WalletPaneController walletPaneController;

    @FXML private Button returnButton;
    @FXML private Label returnMessage;
    @FXML private Label rTitle;
    @FXML private Label rBarcode;
    @FXML private Label rOutAt;
    @FXML private Label rDueAt;
    @FXML private Label rReturnedAt;
    @FXML private Label rFine;
    @FXML private Label rHeld;
    @FXML private Button payReturnedFineButton;

    @FXML private Label holdsTitle;
    @FXML private Label holdsMessage;
    @FXML private TableView<HoldRow> holdsTable;
    @FXML private TableColumn<HoldRow, String> holdTitleCol;
    @FXML private TableColumn<HoldRow, String> holdBarcodeCol;
    @FXML private TableColumn<HoldRow, String> holdShelfCol;
    @FXML private TableColumn<HoldRow, String> holdMemberCol;
    @FXML private TableColumn<HoldRow, String> holdUntilCol;

    private MemberSummary currentMember;
    private Fine lastReturnedFine;

    private record MemberStatus(List<Loan> loans, List<Fine> fines, Wallet wallet, List<Ticket> ready) {
    }

    public CirculationController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        col(holdTitleCol, HoldRow::title);
        col(holdBarcodeCol, HoldRow::barcode);
        // A shelf hold's copy is still on the open shelf: say so, so the desk fetches it to the holds shelf.
        col(holdShelfCol, h -> (h.shelf() == null ? "–" : h.shelf()) + (h.fromShelf() ? " · lấy từ kệ" : ""));
        col(holdMemberCol, HoldRow::fullName);
        col(holdUntilCol, h -> Ui.dateTime(h.holdUntil()));
        loadHolds();
        col(nameCol, MemberSummary::fullName);
        col(emailCol, MemberSummary::email);
        col(cccdCol, MemberSummary::cccdMasked);
        col(statusCol, m -> "ACTIVE".equals(m.status()) ? "Hoạt động" : "Tạm ngưng");

        col(loanTitleCol, l -> l.title() == null ? "" : l.title());
        col(loanBarcodeCol, l -> l.barcode() == null ? "" : l.barcode());
        col(loanOutCol, l -> Ui.date(l.outAt()));
        col(loanDueCol, Ui::due);
        col(loanCodeCol, l -> Ui.orDash(l.ticketCode()));
        col(readyCodeCol, Ticket::code);
        col(readyTitleCol, Ticket::title);
        col(readyBarcodeCol, t -> Ui.orDash(t.barcode()));
        col(readyUntilCol, t -> Ui.dateTime(t.holdUntil()));
        lossButton.disableProperty().bind(loansTable.getSelectionModel().selectedItemProperty().isNull().or(ctx.busy()));
        handOverButton.disableProperty().bind(readyTable.getSelectionModel().selectedItemProperty().isNull().or(ctx.busy()));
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

        memberTable.getSelectionModel().selectedItemProperty().addListener((obs, old, m) -> {
            if (m != null) {
                selectMember(m);
            }
        });

        ctx.selectedMember().addListener((obs, old, m) -> {
            if (m != null && (currentMember == null || !m.memberId().equals(currentMember.memberId()))) {
                selectMember(m);
            }
        });

        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (currentMember != null && memberTable.getScene() != null && memberTable.getScene().getWindow() != null) {
                loadMemberCirculation(currentMember.memberId());
            }
        });

        searchButton.disableProperty().bind(ctx.busy());
        returnButton.disableProperty().bind(ctx.busy());
        payReturnedFineButton.disableProperty().bind(ctx.busy());
        ctx.busy().addListener((obs, o, b) -> updateCheckoutButton());

        if (ctx.selectedMember().get() != null) {
            selectMember(ctx.selectedMember().get());
        } else {
            updateCheckoutButton();
        }
    }

    private String memberName() {
        return currentMember == null ? "" : currentMember.fullName();
    }

    private static <S> void col(TableColumn<S, String> c, Function<S, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue() == null ? "" : f.apply(cd.getValue())));
    }

    private void updateCheckoutButton() {
        checkoutButton.setDisable(ctx.busy().get() || currentMember == null);
    }

    private void selectMember(MemberSummary m) {
        currentMember = m;
        selectedMemberLabel.setText("Thành viên đang chọn: " + m.fullName() + " (" + m.email() + " · " + Ui.orDash(m.cccdMasked()) + ")");
        checkoutMessage.setText("");
        loanMessage.setText("");
        loansTable.getItems().clear(); // the buttons under them must not act on the member picked before
        readyTable.getItems().clear();
        updateCheckoutButton();
        loadMemberCirculation(m.memberId());
    }

    private void loadMemberCirculation(String memberId) {
        ctx.run(() -> new MemberStatus(ctx.api().memberLoans(memberId), ctx.api().memberFines(memberId),
                ctx.api().memberWallet(memberId), ctx.api().deskTickets(memberId, "READY")),
                status -> {
                    loansTable.getItems().setAll(status.loans());
                    readyTable.getItems().setAll(status.ready());
                    int unpaid = Ui.unpaidFineTotal(status.fines());
                    fineTotalLabel.setText("Tiền phạt chưa trả: " + Ui.vnd(unpaid));
                    fineTotalLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
                    fineTotalLabel.getStyleClass().add(unpaid > 0 ? "fine-unpaid" : "fine-clear");
                    walletPaneController.show(memberId, memberName(), status.wallet());
                },
                e -> Ui.status(checkoutMessage, Ui.message(e), false));
    }

    @FXML
    private void onSearch() {
        String q = searchField.getText() == null ? "" : searchField.getText().strip();
        ctx.run(() -> ctx.api().searchMembers(q), items -> {
            memberTable.getItems().setAll(items);
            if (items.size() == 1) {
                memberTable.getSelectionModel().selectFirst();
            }
            Ui.status(searchMessage, items.isEmpty() ? "Không tìm thấy thành viên nào."
                    : "Tìm thấy " + items.size() + " thành viên" + (items.size() >= LibraryApi.DEFAULT_PAGE_SIZE
                    ? " (hiện " + LibraryApi.DEFAULT_PAGE_SIZE + " kết quả đầu)." : "."), true);
        }, e -> Ui.status(searchMessage, Ui.message(e), false));
    }

    @FXML
    private void onCheckout() {
        MemberSummary m = currentMember;
        if (m == null) {
            Ui.status(checkoutMessage, "Chưa chọn thành viên.", false);
            return;
        }
        String memberId = m.memberId();
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            return ctx.api().deskCheckout(memberId, tagId);
        }, loan -> {
            if (loan == null) {
                return;
            }
            Ui.status(checkoutMessage, "Đã cho mượn: " + loan.title() + " (" + loan.barcode()
                    + "), hạn trả " + Ui.date(loan.dueAt()) + ".", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(checkoutMessage, Ui.message(e), false));
    }

    /** "Giao sách": the member came for the held copy of a READY ticket. */
    @FXML
    private void onHandOver() {
        Ticket ready = readyTable.getSelectionModel().getSelectedItem();
        if (ready == null) {
            return;
        }
        ctx.run(() -> ctx.api().handOver(ready.ticketId()), t -> {
            Ui.status(loanMessage, "Đã giao sách: " + t.title() + " (" + Ui.orDash(t.barcode()) + "), phiếu " + t.code() + ".", true);
            loadHolds();
            ctx.serverDataChanged();
        }, e -> Ui.status(loanMessage, Ui.message(e), false));
    }

    /** "Mất / hỏng": reads the loan's ticket (its report and suggested amounts), asks for the outcome, sends it. */
    @FXML
    private void onLoss() {
        Loan loan = loansTable.getSelectionModel().getSelectedItem();
        if (loan == null || currentMember == null) {
            return;
        }
        String memberId = currentMember.memberId();
        ctx.run(() -> ctx.api().deskTickets(memberId, "BORROWED").stream()
                        .filter(t -> loan.loanId().equals(t.loanId())).findFirst().orElse(null),
                ticket -> {
                    if (ticket == null) {
                        Ui.status(loanMessage, "Lượt mượn này không còn mở.", false);
                        ctx.serverDataChanged();
                        return;
                    }
                    Dialogs.resolve(ticket).ifPresent(choice -> resolve(ticket, choice));
                }, e -> Ui.status(loanMessage, Ui.message(e), false));
    }

    private void resolve(Ticket ticket, LossDecision.Choice choice) {
        ctx.run(() -> ctx.api().resolveTicket(ticket.ticketId(), choice.outcome(), choice.chargeVnd()), r -> {
            Ui.status(loanMessage, resolved(choice.outcome(), ticket.title(), r), !r.held());
            if (r.held()) {
                loadHolds();
            }
            ctx.serverDataChanged();
        }, e -> Ui.status(loanMessage, Ui.message(e), false));
    }

    static String resolved(String outcome, String title, ResolveResult r) {
        StringBuilder out = new StringBuilder("Đã xác nhận \"").append(LossDecision.label(outcome)).append("\": ").append(title).append('.');
        if (r.charge() != null) {
            out.append(" Khoản thu ").append(Ui.vnd(r.charge().amountVnd())).append('.');
        }
        if (r.overdueFine() != null) {
            out.append(" Phạt quá hạn ").append(Ui.vnd(r.overdueFine().amountVnd())).append('.');
        }
        if (r.heldFor() != null) {
            out.append(" Bản này đang được giữ cho ").append(r.heldFor().fullName()).append(" đến ")
                    .append(Ui.date(r.heldFor().holdUntil())).append(": để lên kệ sách đặt trước, không xếp lại kệ.");
        }
        return out.toString();
    }

    @FXML
    private void onReturn() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            if (tagId == null) {
                return null;
            }
            return ctx.api().deskReturn(tagId);
        }, res -> {
            if (res == null) {
                return;
            }
            showReturnResult(res);
            if (res.held()) {
                loadHolds();
            }
            ctx.serverDataChanged();
        }, e -> Ui.status(returnMessage, Ui.message(e), false));
    }

    /** The holds shelf: copies kept for a member's reservation until they pick them up. */
    @FXML
    private void loadHolds() {
        ctx.run(() -> ctx.api().deskHolds(), rows -> {
            holdsTable.getItems().setAll(rows);
            holdsTitle.setText("Sách đang giữ chờ lấy (" + rows.size() + ")");
            Ui.status(holdsMessage, "", true);
        }, e -> Ui.status(holdsMessage, Ui.message(e), false));
    }

    private void showReturnResult(ReturnResult res) {
        Loan l = res.loan();
        rTitle.setText(l.title() == null ? "–" : l.title());
        rBarcode.setText(l.barcode() == null ? "–" : l.barcode());
        rOutAt.setText(Ui.date(l.outAt()));
        rDueAt.setText(Ui.date(l.dueAt()));
        rReturnedAt.setText(Ui.dateTime(l.returnedAt()));
        lastReturnedFine = res.fine();
        if (res.fine() == null) {
            rFine.setText("Không có");
            rFine.getStyleClass().removeAll("fine-unpaid", "fine-clear");
            rFine.getStyleClass().add("fine-clear");
            setPayButtonVisible(false);
            Ui.status(returnMessage, "Đã trả sách đúng hạn: " + l.title() + " (" + l.barcode() + ").", true);
        } else {
            rFine.setText(Ui.vnd(res.fine().amountVnd()) + (res.fine().isUnpaid() ? " (chưa thu)" : " (đã thu)"));
            rFine.getStyleClass().removeAll("fine-unpaid", "fine-clear");
            rFine.getStyleClass().add(res.fine().isUnpaid() ? "fine-unpaid" : "fine-clear");
            setPayButtonVisible(res.fine().isUnpaid());
            Ui.status(returnMessage, "Đã trả sách quá hạn: " + l.title() + ". Tiền phạt phát sinh: "
                    + Ui.vnd(res.fine().amountVnd()) + ".", false);
        }
        rHeld.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        if (res.heldFor() != null) {
            String who = res.heldFor().fullName() + " đến " + Ui.date(res.heldFor().holdUntil());
            rHeld.setText("Giữ cho " + who);
            rHeld.getStyleClass().add("fine-unpaid");
            // Said apart from the fine and last, so it is what the librarian reads: the copy must not go back on the open shelf.
            Ui.status(returnMessage, "Bản này đang được giữ cho " + who + " (đặt trước): để lên kệ sách đặt trước, không xếp lại kệ."
                    + (res.fine() != null ? " Trả quá hạn, tiền phạt " + Ui.vnd(res.fine().amountVnd()) + "." : ""), false);
        } else {
            rHeld.setText("Không ai chờ: xếp lại kệ");
            rHeld.getStyleClass().add("fine-clear");
        }
    }

    @FXML
    private void onPayReturnedFine() {
        Fine f = lastReturnedFine;
        if (f == null || !f.isUnpaid()) {
            return;
        }
        if (!Ui.confirm("Ghi nhận đã thu khoản phạt " + Ui.vnd(f.amountVnd()) + "?")) {
            return;
        }
        ctx.run(() -> ctx.api().payFine(f.fineId()), paid -> {
            lastReturnedFine = paid;
            rFine.setText(Ui.vnd(paid.amountVnd()) + " (đã thu " + Ui.dateTime(paid.paidAt()) + ")");
            rFine.getStyleClass().removeAll("fine-unpaid", "fine-clear");
            rFine.getStyleClass().add("fine-clear");
            setPayButtonVisible(false);
            Ui.status(returnMessage, "Đã ghi nhận thu tiền phạt " + Ui.vnd(paid.amountVnd()) + ".", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(returnMessage, Ui.message(e), false));
    }

    private void setPayButtonVisible(boolean visible) {
        payReturnedFineButton.setVisible(visible);
        payReturnedFineButton.setManaged(visible);
    }
}
