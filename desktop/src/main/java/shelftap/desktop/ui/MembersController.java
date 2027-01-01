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
import javafx.scene.layout.HBox;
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
    @FXML private TableColumn<MemberCard, MemberCard> cardActionCol;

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

    @FXML private Button editButton;
    @FXML private Button goCirculationButton;
    @FXML private Button goIssueButton;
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

    private MemberDetail current;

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
        col(cardStatusCol, MemberCard::status);
        cardStatusCol.setCellFactory(c -> new TableCell<>() {
            private final Label chip = new Label();

            @Override
            protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) {
                    setGraphic(null);
                    return;
                }
                chip.setText(CardFlows.cardStatusLabel(status));
                chip.getStyleClass().setAll("chip", switch (status) {
                    case LibraryApi.CARD_ACTIVE -> "chip-active";
                    case LibraryApi.CARD_BLOCKED -> "chip-blocked";
                    case LibraryApi.CARD_LOST -> "chip-lost";
                    default -> "chip-muted";
                });
                setGraphic(chip);
            }
        });
        col(cardIssuedCol, c -> c.issuedAt() == null ? "" : DATE_TIME.format(c.issuedAt()));
        col(cardKeyCol, c -> c.keyRegistered() ? "Đã đăng ký" : "Chưa");
        cardActionCol.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        cardActionCol.setCellFactory(c -> new TableCell<>() {
            private final Button lockBtn = new Button("Khóa");
            private final Button unlockBtn = new Button("Mở khóa");
            private final Button lostBtn = new Button("Báo mất");
            private final HBox box = new HBox(6);

            {
                lockBtn.getStyleClass().addAll("danger-button", "small-button");
                unlockBtn.getStyleClass().addAll("primary-button", "small-button");
                lostBtn.getStyleClass().addAll("danger-button", "small-button");
                lockBtn.setOnAction(e -> {
                    MemberCard card = getItem();
                    if (card != null) {
                        onChangeCardStatus(card, LibraryApi.CARD_BLOCKED, "Khóa thẻ " + card.cardId() + " trên máy chủ?");
                    }
                });
                unlockBtn.setOnAction(e -> {
                    MemberCard card = getItem();
                    if (card != null) {
                        onChangeCardStatus(card, LibraryApi.CARD_ACTIVE,
                                "Mở khóa thẻ " + card.cardId() + " trên máy chủ?\n(Nếu chip thẻ đang bị khóa, cần đặt thẻ lên đầu đọc và mở khóa ở tab \"Khóa / mở khóa thẻ\".)");
                    }
                });
                lostBtn.setOnAction(e -> {
                    MemberCard card = getItem();
                    if (card != null) {
                        onChangeCardStatus(card, LibraryApi.CARD_LOST,
                                "Báo mất thẻ " + card.cardId() + "?\nThẻ báo mất sẽ bị chặn hoàn toàn trên máy chủ.");
                    }
                });
            }

            @Override
            protected void updateItem(MemberCard card, boolean empty) {
                super.updateItem(card, empty);
                if (empty || card == null) {
                    setGraphic(null);
                    return;
                }
                box.getChildren().clear();
                boolean busy = ctx.busy().get();
                if (LibraryApi.CARD_ACTIVE.equals(card.status())) {
                    lockBtn.setDisable(busy);
                    lostBtn.setDisable(busy);
                    box.getChildren().addAll(lockBtn, lostBtn);
                } else if (LibraryApi.CARD_BLOCKED.equals(card.status())) {
                    unlockBtn.setDisable(busy);
                    lostBtn.setDisable(busy);
                    box.getChildren().addAll(unlockBtn, lostBtn);
                }
                setGraphic(box.getChildren().isEmpty() ? null : box);
            }
        });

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
        setMemberActions(false);
        ctx.busy().addListener((obs, o, b) -> {
            cardsTable.refresh();
            finesTable.refresh();
        });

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
        current = d;
        setMemberActions(true);
        dName.setText(d.fullName());
        dEmail.setText(d.email());
        dDob.setText(Ui.date(d.dateOfBirth()));
        dCccd.setText(d.cccd());
        dPhone.setText(d.phone());
        dType.setText(CardFlows.memberTypeLabel(d.memberType()));
        boolean active = "ACTIVE".equals(d.status());
        dStatus.setText(active ? "Hoạt động" : "Tạm ngưng");
        dStatus.getStyleClass().setAll("label", "chip", active ? "chip-active" : "chip-blocked");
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

    private void onChangeCardStatus(MemberCard card, String targetStatus, String prompt) {
        if (!Ui.confirm(prompt)) {
            return;
        }
        ctx.runVoid(() -> ctx.api().setCardStatus(card.cardId(), targetStatus), () -> {
            Ui.status(detailMessage, "Đã đổi trạng thái thẻ " + card.cardId() + " sang "
                    + CardFlows.cardStatusLabel(targetStatus) + ".", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, Ui.message(e), false));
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

    private void setMemberActions(boolean on) {
        editButton.setDisable(!on);
        goCirculationButton.setDisable(!on);
        goIssueButton.setDisable(!on);
    }

    /** Opens Mượn / trả with this member already chosen (it follows ctx.selectedMember). */
    @FXML
    private void onGoCirculation() {
        ctx.showDeskPane(AppContext.DeskPane.CIRCULATION);
    }

    /** Opens Phát hành thẻ with this member already chosen. */
    @FXML
    private void onGoIssue() {
        ctx.showDeskPane(AppContext.DeskPane.ISSUE);
    }

    @FXML
    private void onGoCardLock() {
        ctx.showDeskPane(AppContext.DeskPane.CARD_LOCK);
    }

    private void clearDetail() {
        current = null;
        setMemberActions(false);
        for (Label l : List.of(dEmail, dDob, dCccd, dPhone, dType, dId)) {
            l.setText("–");
        }
        dName.setText("Chưa chọn thành viên");
        dStatus.setText("");
        dStatus.getStyleClass().removeAll("chip", "chip-active", "chip-blocked");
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
    private void onEdit() {
        MemberDetail d = current;
        if (d == null) {
            return;
        }
        MemberEditDialog.show(d).ifPresent(u -> ctx.run(() -> ctx.api().updateMember(d.memberId(), u), saved -> {
            Ui.status(detailMessage, "Đã lưu thông tin của " + saved.fullName()
                    + ". Nếu thành viên có thẻ, vào \"Sửa hồ sơ trên thẻ\" để ghi lại hồ sơ lên thẻ.", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(detailMessage, "Lưu thất bại: " + Ui.message(e), false)));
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
