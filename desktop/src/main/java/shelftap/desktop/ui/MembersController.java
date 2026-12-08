package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.util.StringConverter;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.MemberCard;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.api.NewMember;
import shelftap.desktop.api.Wallet;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.MemberForm;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

/** Member search, detail with cards, current loans, unpaid fines (with desk payment), and registration. */
public class MembersController {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault());

    private final AppContext ctx;

    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private TableView<MemberSummary> table;
    @FXML private TableColumn<MemberSummary, String> nameCol;
    @FXML private TableColumn<MemberSummary, String> emailCol;
    @FXML private TableColumn<MemberSummary, String> typeCol;
    @FXML private TableColumn<MemberSummary, String> statusCol;
    @FXML private TableColumn<MemberSummary, String> cccdCol;
    @FXML private Label searchMessage;

    @FXML private Label dName;
    @FXML private Label dEmail;
    @FXML private Label dDob;
    @FXML private Label dCccd;
    @FXML private Label dPhone;
    @FXML private Label dType;
    @FXML private Label dStatus;
    @FXML private Label dId;
    @FXML private TableView<MemberCard> cardsTable;
    @FXML private TableColumn<MemberCard, String> cardIdCol;
    @FXML private TableColumn<MemberCard, String> cardStatusCol;
    @FXML private TableColumn<MemberCard, String> cardIssuedCol;
    @FXML private TableColumn<MemberCard, String> cardKeyCol;

    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;

    @FXML private Label fineTotalLabel;
    @FXML private TableView<Fine> finesTable;
    @FXML private TableColumn<Fine, String> fineAmountCol;
    @FXML private TableColumn<Fine, String> fineStatusCol;
    @FXML private TableColumn<Fine, Fine> fineActionCol;

    @FXML private WalletPaneController walletPaneController;
    @FXML private Label detailMessage;

    @FXML private TextField fName;
    @FXML private TextField fEmail;
    @FXML private DatePicker fDob;
    @FXML private TextField fCccd;
    @FXML private TextField fPhone;
    @FXML private ComboBox<String> fType;
    @FXML private PasswordField fPassword;
    @FXML private Button registerButton;
    @FXML private Label formMessage;

    private record FullDetail(MemberDetail detail, List<Loan> loans, List<Fine> fines, Wallet wallet) {
    }

    public MembersController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        col(nameCol, MemberSummary::fullName);
        col(emailCol, MemberSummary::email);
        col(typeCol, m -> CardFlows.memberTypeLabel(m.memberType()));
        col(statusCol, m -> "ACTIVE".equals(m.status()) ? "Hoạt động" : "Tạm ngưng");
        col(cccdCol, MemberSummary::cccdMasked);
        col(cardIdCol, MemberCard::cardId);
        col(cardStatusCol, c -> CardFlows.cardStatusLabel(c.status()));
        col(cardIssuedCol, c -> c.issuedAt() == null ? "" : DATE_TIME.format(c.issuedAt()));
        col(cardKeyCol, c -> c.keyRegistered() ? "Đã đăng ký" : "Chưa");

        col(loanTitleCol, l -> l.title() == null ? "" : l.title());
        col(loanBarcodeCol, l -> l.barcode() == null ? "" : l.barcode());
        col(loanOutCol, l -> Ui.date(l.outAt()));
        col(loanDueCol, l -> Ui.date(l.dueAt()));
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

        col(fineAmountCol, f -> Ui.vnd(f.amountVnd()));
        col(fineStatusCol, f -> f.isUnpaid() ? "Chưa thu" : "Đã thu (" + Ui.dateTime(f.paidAt()) + ")");
        fineActionCol.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        fineActionCol.setCellFactory(c -> new TableCell<>() {
            private final Button payBtn = new Button("Ghi nhận đã thu");

            {
                payBtn.setOnAction(e -> {
                    Fine f = getItem();
                    if (f != null) {
                        onPayFine(f);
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

        table.getSelectionModel().selectedItemProperty().addListener((obs, old, m) -> {
            ctx.selectedMember().set(m);
            loadDetail(m);
        });
        searchButton.disableProperty().bind(ctx.busy());
        registerButton.disableProperty().bind(ctx.busy());
        ctx.busy().addListener((obs, o, b) -> finesTable.refresh());

        fType.setItems(FXCollections.observableArrayList(LibraryApi.MEMBER_TYPES));
        fType.setConverter(new StringConverter<>() {
            @Override
            public String toString(String t) {
                return t == null ? "" : CardFlows.memberTypeLabel(t);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        fDob.setConverter(new StringConverter<>() {
            @Override
            public String toString(LocalDate d) {
                return Ui.date(d);
            }

            @Override
            public LocalDate fromString(String s) {
                try {
                    return s == null || s.isBlank() ? null : LocalDate.parse(s.strip(), Ui.DATE);
                } catch (RuntimeException e) {
                    return null;
                }
            }
        });
        Ui.digitsOnly(fCccd, 12);
        ctx.serverDataVersion().addListener((obs, o, n) -> refreshSelected());
        clearDetail();
    }

    private static <S> void col(TableColumn<S, String> c, Function<S, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue() == null ? "" : f.apply(cd.getValue())));
    }

    @FXML
    private void onSearch() {
        String q = searchField.getText() == null ? "" : searchField.getText().strip();
        ctx.run(() -> ctx.api().searchMembers(q), this::showResults,
                e -> Ui.status(searchMessage, Ui.message(e), false));
    }

    private void showResults(List<MemberSummary> items) {
        table.getItems().setAll(items);
        if (items.size() == 1) {
            table.getSelectionModel().selectFirst();
        }
        Ui.status(searchMessage, items.isEmpty() ? "Không tìm thấy thành viên nào."
                : "Tìm thấy " + items.size() + " thành viên" + (items.size() >= LibraryApi.DEFAULT_PAGE_SIZE
                ? " (chỉ hiện " + LibraryApi.DEFAULT_PAGE_SIZE + " kết quả đầu, hãy tìm cụ thể hơn)." : "."), true);
    }

    private void loadDetail(MemberSummary m) {
        if (m == null) {
            clearDetail();
            return;
        }
        String id = m.memberId();
        ctx.run(() -> new FullDetail(ctx.api().member(id), ctx.api().memberLoans(id), ctx.api().memberFines(id),
                ctx.api().memberWallet(id)),
                this::showDetail, e -> {
                    clearDetail();
                    Ui.status(detailMessage, Ui.message(e), false);
                });
    }

    private void showDetail(FullDetail full) {
        MemberDetail d = full.detail();
        dName.setText(d.fullName());
        dEmail.setText(d.email());
        dDob.setText(Ui.date(d.dateOfBirth()));
        dCccd.setText(d.cccd());
        dPhone.setText(d.phone());
        dType.setText(CardFlows.memberTypeLabel(d.memberType()));
        dStatus.setText("ACTIVE".equals(d.status()) ? "Hoạt động" : "Tạm ngưng");
        dId.setText(d.memberId());
        cardsTable.getItems().setAll(d.cards());
        loansTable.getItems().setAll(full.loans());
        finesTable.getItems().setAll(full.fines());
        updateFineTotal(full.fines());
        walletPaneController.show(d.memberId(), d.fullName(), full.wallet());
        Ui.status(detailMessage, "", true);
    }

    private void updateFineTotal(List<Fine> fines) {
        int unpaid = Ui.unpaidFineTotal(fines);
        fineTotalLabel.setText("Tiền phạt chưa trả: " + Ui.vnd(unpaid));
        fineTotalLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        fineTotalLabel.getStyleClass().add(unpaid > 0 ? "fine-unpaid" : "fine-clear");
    }

    private void onPayFine(Fine fine) {
        if (!Ui.confirm("Ghi nhận đã thu khoản phạt " + Ui.vnd(fine.amountVnd()) + "?")) {
            return;
        }
        ctx.run(() -> ctx.api().payFine(fine.fineId()), paid -> {
            Ui.status(detailMessage, "Đã ghi nhận thu tiền phạt " + Ui.vnd(paid.amountVnd()) + ".", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, Ui.message(e), false));
    }

    private void clearDetail() {
        for (Label l : List.of(dName, dEmail, dDob, dCccd, dPhone, dType, dStatus, dId)) {
            l.setText("–");
        }
        cardsTable.getItems().clear();
        loansTable.getItems().clear();
        finesTable.getItems().clear();
        updateFineTotal(List.of());
        walletPaneController.clear();
    }

    /** Reloads the selected member's detail (e.g. after a card, loan, or fine changed on another screen). */
    private void refreshSelected() {
        if (table.getScene() == null || table.getScene().getWindow() == null) {
            return; // a screen left behind by logout: do not fetch (and audit) member records for it
        }
        loadDetail(table.getSelectionModel().getSelectedItem());
    }

    @FXML
    private void onRegister() {
        String dobText = fDob.getEditor().getText();
        LocalDate dob = fDob.getConverter().fromString(dobText);
        NewMember m = new NewMember(
                fName.getText() == null ? null : fName.getText().strip(),
                fEmail.getText() == null ? null : fEmail.getText().strip(),
                dob,
                fCccd.getText(),
                fPhone.getText() == null ? null : fPhone.getText().strip(),
                fType.getValue(),
                fPassword.getText());
        List<String> problems = MemberForm.problems(m, LocalDate.now());
        if (!problems.isEmpty()) {
            Ui.status(formMessage, String.join("\n", problems), false);
            return;
        }
        fPassword.clear();
        ctx.run(() -> ctx.api().createMember(m), id -> {
            Ui.status(formMessage, "Đã đăng ký thành viên " + m.fullName() + " (mã " + id + ").", true);
            fName.clear();
            fEmail.clear();
            fDob.setValue(null);
            fDob.getEditor().clear();
            fCccd.clear();
            fPhone.clear();
            fType.setValue(null);
            searchField.setText(m.cccd());
            onSearch();
        }, e -> Ui.status(formMessage, Ui.message(e), false));
    }
}
