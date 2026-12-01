package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import shelftap.desktop.api.Wallet;
import shelftap.desktop.api.WalletTx;

import java.time.LocalDate;

/**
 * Wallet block of the librarian screens ("Thành viên" and "Mượn / trả"): balance, annual fee status, the 20 newest
 * transactions and cash top-up at the desk ({@code POST /api/members/{id}/wallet/cash-topup}, after a confirmation).
 * The parent screen loads the wallet together with the rest of the member and hands it over with {@link #show}.
 */
public class WalletPaneController {
    public static final long MIN_CASH_VND = 10_000;
    public static final long MAX_CASH_VND = 2_000_000;

    private final AppContext ctx;

    @FXML private Label balanceLabel;
    @FXML private Label feeLabel;
    @FXML private TextField amountField;
    @FXML private Button cashButton;
    @FXML private Label message;
    @FXML private TableView<WalletTx> txTable;
    @FXML private TableColumn<WalletTx, String> atCol;
    @FXML private TableColumn<WalletTx, String> kindCol;
    @FXML private TableColumn<WalletTx, String> amountCol;
    @FXML private TableColumn<WalletTx, String> afterCol;

    private String memberId;
    private String memberName;

    public WalletPaneController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        atCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.dateTime(cd.getValue().at())));
        kindCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.walletKindLabel(cd.getValue().kind())));
        amountCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(
                (cd.getValue().amountVnd() > 0 ? "+" : "") + Ui.vnd(cd.getValue().amountVnd())));
        afterCol.setCellValueFactory(cd -> new ReadOnlyStringWrapper(Ui.vnd(cd.getValue().balanceAfter())));
        cashButton.disableProperty().bind(ctx.busy());
        clear();
    }

    /** Shows {@code wallet} of the member; enables cash top-up for them. */
    public void show(String memberId, String memberName, Wallet wallet) {
        this.memberId = memberId;
        this.memberName = memberName;
        balanceLabel.setText("Số dư: " + Ui.vnd(wallet.balanceVnd()));
        feeLabel.setText(Ui.feeText(wallet, LocalDate.now()));
        feeLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        feeLabel.getStyleClass().add(wallet.feeDue(LocalDate.now()) ? "fine-unpaid" : "fine-clear");
        txTable.getItems().setAll(wallet.transactions());
        amountField.setDisable(false);
    }

    /** No member: empty and disabled. */
    public void clear() {
        memberId = null;
        memberName = null;
        balanceLabel.setText("Số dư: –");
        feeLabel.setText("");
        txTable.getItems().clear();
        amountField.clear();
        amountField.setDisable(true);
        message.setText("");
    }

    @FXML
    private void onCashTopup() {
        if (memberId == null) {
            Ui.status(message, "Chưa chọn thành viên.", false);
            return;
        }
        Long amount = Ui.parseVnd(amountField.getText());
        if (amount == null || amount < MIN_CASH_VND || amount > MAX_CASH_VND) {
            Ui.status(message, "Số tiền nạp từ " + Ui.vnd(MIN_CASH_VND) + " đến " + Ui.vnd(MAX_CASH_VND) + ".", false);
            return;
        }
        if (!Ui.confirm("Xác nhận đã nhận " + Ui.vnd(amount) + " tiền mặt từ " + memberName + " và nạp vào ví?")) {
            return;
        }
        String id = memberId;
        String name = memberName;
        ctx.run(() -> ctx.api().cashTopup(id, amount), wallet -> {
            amountField.clear();
            show(id, name, wallet);
            Ui.status(message, "Đã nạp " + Ui.vnd(amount) + " tiền mặt. Số dư mới " + Ui.vnd(wallet.balanceVnd()) + ".", true);
            ctx.serverDataChanged(); // the other librarian screens reload
        }, e -> Ui.status(message, Ui.message(e), false));
    }
}
