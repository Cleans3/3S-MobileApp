package shelftap.desktop.ui;

import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.util.StringConverter;
import javafx.scene.layout.HBox;
import shelftap.desktop.api.CreatedMember;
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
import shelftap.desktop.ui.flow.StaffForm;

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
    @FXML private TableColumn<MemberSummary, String> identityCol;
    @FXML private Label searchMessage;

    @FXML private Label dName;
    @FXML private Label dEmail;
    @FXML private Label dDob;
    @FXML private Label dCccd;
    @FXML private Label dPhone;
    @FXML private Label dType;
    @FXML private Label dStatus;
    @FXML private Label dId;
    @FXML private Label dIdentity;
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
    @FXML private HBox fPasswordHost;
    private final GeneratedPasswordBox fPassword = new GeneratedPasswordBox();
    @FXML private Button registerButton;
    @FXML private Label formMessage;

    @FXML private Button editButton;
    @FXML private Button suspendButton;
    @FXML private Button lostButton;
    @FXML private Button reissueButton;

    private final BooleanProperty hasDetail = new SimpleBooleanProperty();
    private MemberDetail current;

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
        col(cccdCol, m -> Ui.orDash(m.cccdMasked()));
        col(identityCol, m -> identityText(m.identityVerified()));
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
        editButton.disableProperty().bind(hasDetail.not().or(ctx.busy()));
        suspendButton.disableProperty().bind(hasDetail.not().or(ctx.busy()));
        reissueButton.disableProperty().bind(hasDetail.not().or(ctx.busy()));
        lostButton.disableProperty().bind(ctx.busy().or(Bindings.createBooleanBinding(
                () -> !canMarkLost(cardsTable.getSelectionModel().getSelectedItem()),
                cardsTable.getSelectionModel().selectedItemProperty())));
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
        fDob.setConverter(Ui.dateConverter());
        fPasswordHost.getChildren().add(fPassword);
        HBox.setHgrow(fPassword, javafx.scene.layout.Priority.ALWAYS);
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
        current = d;
        hasDetail.set(true);
        suspendButton.setText(isSuspended(d) ? "Mở khóa thành viên" : "Tạm khóa thành viên");
        dName.setText(d.fullName());
        dEmail.setText(d.email());
        dDob.setText(d.dateOfBirth() == null ? "—" : Ui.date(d.dateOfBirth()));
        dCccd.setText(Ui.orDash(d.cccd()));
        dPhone.setText(Ui.orDash(d.phone()));
        dIdentity.setText(identityText(d.identityVerified()));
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
        current = null;
        hasDetail.set(false);
        suspendButton.setText("Tạm khóa thành viên");
        for (Label l : List.of(dName, dEmail, dDob, dCccd, dPhone, dType, dStatus, dId, dIdentity)) {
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

    /** The badge text of a member who registered in the app and has not been identified at the desk. */
    static String identityText(boolean verified) {
        return verified ? "Đã xác minh" : "Chưa xác minh danh tính";
    }

    private static boolean canMarkLost(MemberCard c) {
        return c != null && (LibraryApi.CARD_ACTIVE.equals(c.status()) || LibraryApi.CARD_BLOCKED.equals(c.status()));
    }

    @FXML
    private void onEditMember() {
        MemberDetail d = current;
        if (d == null) {
            return;
        }
        Dialogs.member(d).ifPresent(edit -> ctx.run(() -> ctx.api().updateMember(d.memberId(), edit), saved -> {
            Ui.status(detailMessage, "Đã cập nhật hồ sơ " + saved.fullName() + "."
                    + (saved.cards().isEmpty() ? "" : " Hồ sơ ghi trên thẻ chưa đổi: ghi lại ở tab \"Sửa hồ sơ trên thẻ\"."), true);
            int i = table.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                String cccd = saved.cccd();
                table.getItems().set(i, new MemberSummary(saved.memberId(), saved.fullName(), saved.email(),
                        saved.memberType(), saved.status(),
                        cccd == null ? null : "********" + cccd.substring(Math.max(0, cccd.length() - 4)),
                        saved.identityVerified()));
                table.getSelectionModel().select(i);
            }
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, Ui.message(e), false)));
    }

    private static boolean isSuspended(MemberDetail d) {
        return "SUSPENDED".equals(d.status());
    }

    /** Suspend or reactivate the selected member; suspending signs the member out on every device. */
    @FXML
    private void onToggleSuspend() {
        MemberDetail d = current;
        int i = table.getSelectionModel().getSelectedIndex();
        if (d == null) {
            return;
        }
        boolean suspend = !isSuspended(d);
        String target = suspend ? "SUSPENDED" : "ACTIVE";
        if (!Ui.confirm(suspend
                ? "Tạm khóa thành viên " + d.fullName() + "? Thành viên sẽ bị đăng xuất khỏi mọi thiết bị và không mượn, gia hạn hay đặt trước được cho đến khi mở khóa."
                : "Mở khóa thành viên " + d.fullName() + "?")) {
            return;
        }
        ctx.runVoid(() -> ctx.api().setMemberStatus(d.memberId(), target), () -> {
            Ui.status(detailMessage, suspend ? "Đã tạm khóa " + d.fullName() + "." : "Đã mở khóa " + d.fullName() + ".", true);
            if (i >= 0 && i < table.getItems().size() && table.getItems().get(i).memberId().equals(d.memberId())) {
                MemberSummary old = table.getItems().get(i);
                table.getItems().set(i, new MemberSummary(old.memberId(), old.fullName(), old.email(), old.memberType(),
                        target, old.cccdMasked(), old.identityVerified()));
                table.getSelectionModel().select(i);
            }
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, Ui.message(e), false));
    }

    @FXML
    private void onMarkLost() {
        MemberCard card = cardsTable.getSelectionModel().getSelectedItem();
        if (current == null || !canMarkLost(card)) {
            return;
        }
        if (!Ui.confirm("Báo mất thẻ " + card.cardId() + " của " + current.fullName()
                + "? Thẻ sẽ không dùng được nữa và việc này không hoàn tác.")) {
            return;
        }
        ctx.runVoid(() -> ctx.api().setCardStatus(card.cardId(), LibraryApi.CARD_LOST), () -> {
            Ui.status(detailMessage, "Đã báo mất thẻ " + card.cardId() + ". Phát hành thẻ mới nếu thành viên cần.", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, Ui.message(e), false));
    }

    /** Re-issue is the normal issue flow: confirm, then hand the member to the "Phát hành thẻ" tab. */
    @FXML
    private void onReissue() {
        MemberSummary m = table.getSelectionModel().getSelectedItem();
        if (current == null || m == null) {
            return;
        }
        boolean live = current.cards().stream()
                .anyMatch(c -> LibraryApi.CARD_ACTIVE.equals(c.status()) || LibraryApi.CARD_BLOCKED.equals(c.status()));
        if (!Ui.confirm("Phát hành lại thẻ cho " + current.fullName() + "?"
                + (live ? " Thẻ đang dùng hoặc bị khóa của thành viên sẽ bị thu hồi khi thẻ mới được phát hành." : "")
                + " Cần một thẻ trắng trong đầu đọc.")) {
            return;
        }
        ctx.selectedMember().set(null); // so the issue tab picks the member up even if it showed the same one
        ctx.selectedMember().set(m);
        ctx.requestedTab().set("issue");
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
                fPassword.password());
        List<String> problems = MemberForm.problems(m, LocalDate.now());
        if (!problems.isEmpty()) {
            Ui.status(formMessage, String.join("\n", problems), false);
            return;
        }
        ctx.run(() -> ctx.api().createMember(m), (CreatedMember created) -> {
            Ui.status(formMessage, "Đã đăng ký thành viên " + m.fullName() + " (mã " + created.memberId() + "). "
                    + StaffForm.emailResult(m.email(), created.emailSent()), true);
            Dialogs.createdAccount("Đã đăng ký thành viên", m.fullName(), m.email(), m.initialPassword(),
                    created.emailSent());
            fPassword.reset();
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
