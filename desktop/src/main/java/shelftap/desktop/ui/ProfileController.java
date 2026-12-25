package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import shelftap.desktop.api.Fine;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.CardFlows.FieldDiff;
import shelftap.desktop.ui.flow.CardFlows.ProfileCheck;
import shelftap.desktop.util.PhotoResizer;
import shelftap.desktop.util.PinRules;

import java.io.File;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

/**
 * Card profile vs database (C5 read, C6 rewrite, C9 replace photo), plus the member's current loans and unpaid fines
 * with desk fine-payment recording.
 */
public class ProfileController {
    private final AppContext ctx;

    @FXML private PasswordField pinField;
    @FXML private Button readButton;
    @FXML private Button pickButton;
    @FXML private Label message;
    @FXML private Label memberInfo;
    @FXML private TableView<FieldDiff> diffTable;
    @FXML private TableColumn<FieldDiff, String> fieldCol;
    @FXML private TableColumn<FieldDiff, String> cardCol;
    @FXML private TableColumn<FieldDiff, String> dbCol;
    @FXML private TableColumn<FieldDiff, String> matchCol;
    @FXML private ImageView photoView;
    @FXML private Button rewriteButton;
    @FXML private Button photoButton;

    @FXML private TableView<Loan> loansTable;
    @FXML private TableColumn<Loan, String> loanTitleCol;
    @FXML private TableColumn<Loan, String> loanBarcodeCol;
    @FXML private TableColumn<Loan, String> loanOutCol;
    @FXML private TableColumn<Loan, String> loanDueCol;
    @FXML private TableColumn<Loan, String> loanCodeCol;

    @FXML private Label fineTotalLabel;
    @FXML private TableView<Fine> finesTable;
    @FXML private TableColumn<Fine, String> fineAmountCol;
    @FXML private TableColumn<Fine, String> fineStatusCol;
    @FXML private TableColumn<Fine, Fine> fineActionCol;
    @FXML private Label fineMessage;

    private ProfileCheck check;

    private record LoadedProfile(ProfileCheck check, List<Loan> loans, List<Fine> fines) {
    }

    private record CirculationData(List<Loan> loans, List<Fine> fines) {
    }

    public ProfileController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        Ui.digitsOnly(pinField, PinRules.LENGTH);
        col(fieldCol, FieldDiff::field);
        col(cardCol, d -> d.onCard() == null ? "–" : d.onCard());
        col(dbCol, d -> d.inDatabase() == null ? "–" : d.inDatabase());
        col(matchCol, d -> d.matches() ? "✓" : "✗");
        diffTable.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(FieldDiff d, boolean empty) {
                super.updateItem(d, empty);
                getStyleClass().remove("diff-row");
                if (!empty && d != null && !d.matches()) {
                    getStyleClass().add("diff-row");
                }
            }
        });

        setupLoansAndFinesTables();

        readButton.disableProperty().bind(ctx.busy());
        pickButton.disableProperty().bind(ctx.busy());
        rewriteButton.setDisable(true);
        photoButton.setDisable(true);
        ctx.busy().addListener((obs, o, b) -> updateButtons());
        ctx.cardGeneration().addListener((obs, o, n) -> clear("Thẻ đã được rút ra; đọc lại để tiếp tục."));
        ctx.serverDataVersion().addListener((obs, o, n) -> reloadLoansAndFines());
    }

    private void setupLoansAndFinesTables() {
        col(loanTitleCol, l -> l.title() == null ? "" : l.title());
        col(loanBarcodeCol, l -> l.barcode() == null ? "" : l.barcode());
        col(loanOutCol, l -> Ui.date(l.outAt()));
        col(loanDueCol, Ui::due);
        col(loanCodeCol, l -> Ui.orDash(l.ticketCode()));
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

        col(fineAmountCol, f -> Ui.fineAmount(f.amountVnd(), f.kind()));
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
    }

    private static <S> void col(TableColumn<S, String> c, Function<S, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue() == null ? "" : f.apply(cd.getValue())));
    }

    private void updateButtons() {
        boolean busy = ctx.busy().get();
        rewriteButton.setDisable(busy || check == null || check.expected() == null);
        photoButton.setDisable(busy || check == null);
        finesTable.refresh();
    }

    private void clear(String text) {
        check = null;
        diffTable.getItems().clear();
        loansTable.getItems().clear();
        finesTable.getItems().clear();
        updateFineTotal(List.of());
        fineMessage.setText("");
        photoView.setImage(null);
        memberInfo.setText("");
        Ui.status(message, text, true);
        updateButtons();
    }

    @FXML
    private void onRead() {
        compare(null);
    }

    @FXML
    private void onComparePicked() {
        MemberSummary m = ctx.selectedMember().get();
        if (m == null) {
            Ui.status(message, "Chưa chọn thành viên ở tab Thành viên.", false);
            return;
        }
        compare(m.memberId());
    }

    /** Verifies the PIN if the session has none, then reads and compares. {@code memberId} null means find by CCCD. */
    private void compare(String memberId) {
        String pin = pinField.getText();
        pinField.clear();
        CardStatus s = ctx.cardStatus().get();
        boolean needPin = s == null || !s.pinOk();
        if (needPin && !PinRules.isSixDigits(pin)) {
            Ui.status(message, "Thẻ chưa xác thực PIN: mời thành viên nhập PIN (6 chữ số).", false);
            pinField.requestFocus();
            return;
        }
        ctx.run(() -> {
            if (!ctx.card().status().pinOk()) {
                CardFlows.PinCheck pc = ctx.flows().verifyPin(pin);
                if (!pc.result().isOk()) {
                    throw new IllegalStateException(pc.result().message()
                            + (pc.serverWarning() == null ? "" : ". " + pc.serverWarning()));
                }
            }
            ProfileCheck pc = memberId == null ? ctx.flows().checkProfile() : ctx.flows().checkProfile(memberId);
            List<Loan> loans = pc.member() == null ? List.of() : ctx.api().memberLoans(pc.member().memberId());
            List<Fine> fines = pc.member() == null ? List.of() : ctx.api().memberFines(pc.member().memberId());
            return new LoadedProfile(pc, loans, fines);
        }, this::show, e -> {
            clear("");
            Ui.status(message, Ui.message(e), false);
        });
    }

    private void show(LoadedProfile loaded) {
        ProfileCheck c = loaded.check();
        check = c;
        diffTable.getItems().setAll(c.diffs());
        photoView.setImage(Ui.image(c.photo()));
        loansTable.getItems().setAll(loaded.loans());
        finesTable.getItems().setAll(loaded.fines());
        updateFineTotal(loaded.fines());
        fineMessage.setText("");

        if (c.member() == null) {
            Ui.status(memberInfo, "Không tìm thấy thành viên trong CSDL khớp với thẻ " + c.cardId()
                    + ". Chọn thành viên ở tab Thành viên rồi bấm \"So với thành viên đang chọn\".", false);
        } else {
            boolean ownsCard = c.member().cards().stream().anyMatch(mc -> mc.cardId().equalsIgnoreCase(c.cardId()));
            Ui.status(memberInfo, "Thẻ " + c.cardId() + " · thành viên " + c.member().fullName() + " (" + c.member().email()
                    + ")" + (ownsCard ? "" : " · CHÚ Ý: thẻ này không có trong danh sách thẻ của thành viên"), ownsCard);
        }
        long diffs = c.diffs().stream().filter(d -> !d.matches()).count();
        if (c.member() != null) {
            Ui.status(message, diffs == 0 ? "Hồ sơ trên thẻ khớp với CSDL." : "Có " + diffs + " trường khác CSDL (tô đỏ).",
                    diffs == 0);
        } else {
            Ui.status(message, "Đã đọc hồ sơ trên thẻ.", true);
        }
        updateButtons();
    }

    private void updateFineTotal(List<Fine> fines) {
        int unpaid = Ui.unpaidFineTotal(fines);
        fineTotalLabel.setText("Tiền phạt chưa trả: " + Ui.vnd(unpaid));
        fineTotalLabel.getStyleClass().removeAll("fine-unpaid", "fine-clear");
        fineTotalLabel.getStyleClass().add(unpaid > 0 ? "fine-unpaid" : "fine-clear");
    }

    private void reloadLoansAndFines() {
        if (check == null || check.member() == null || diffTable.getScene() == null || diffTable.getScene().getWindow() == null) {
            return;
        }
        String memberId = check.member().memberId();
        ctx.run(() -> new CirculationData(ctx.api().memberLoans(memberId), ctx.api().memberFines(memberId)),
                data -> {
                    loansTable.getItems().setAll(data.loans());
                    finesTable.getItems().setAll(data.fines());
                    updateFineTotal(data.fines());
                },
                e -> Ui.status(fineMessage, Ui.message(e), false));
    }

    private void onPayFine(Fine fine) {
        if (!Ui.confirm("Ghi nhận đã thu khoản phạt " + Ui.vnd(fine.amountVnd()) + "?")) {
            return;
        }
        String memberId = check == null || check.member() == null ? null : check.member().memberId();
        ctx.run(() -> {
            ctx.api().payFine(fine.fineId());
            if (memberId == null) {
                return new CirculationData(List.of(), List.of());
            }
            return new CirculationData(ctx.api().memberLoans(memberId), ctx.api().memberFines(memberId));
        }, data -> {
            loansTable.getItems().setAll(data.loans());
            finesTable.getItems().setAll(data.fines());
            updateFineTotal(data.fines());
            Ui.status(fineMessage, "Đã ghi nhận thu tiền phạt " + Ui.vnd(fine.amountVnd()) + ".", true);
            ctx.serverDataChanged();
        }, e -> Ui.status(fineMessage, Ui.message(e), false));
    }

    @FXML
    private void onRewrite() {
        ProfileCheck c = check;
        if (c == null || c.expected() == null) {
            return;
        }
        if (!Ui.confirm("Ghi đè hồ sơ trên thẻ bằng dữ liệu trong CSDL của " + c.member().fullName() + "?")) {
            return;
        }
        String memberId = c.member().memberId();
        ctx.run(() -> {
            ctx.flows().rewriteProfile(c.expected());
            ProfileCheck refreshed = ctx.flows().checkProfile(memberId);
            return new LoadedProfile(refreshed, ctx.api().memberLoans(memberId), ctx.api().memberFines(memberId));
        }, r -> {
            show(r);
            Ui.status(message, "Đã ghi lại hồ sơ lên thẻ. " + message.getText(), r.check().allMatch());
        }, e -> Ui.status(message, "Ghi hồ sơ thất bại: " + Ui.message(e), false));
    }

    @FXML
    private void onReplacePhoto() {
        ProfileCheck c = check;
        if (c == null) {
            return;
        }
        FileChooser fc = new FileChooser();
        fc.setTitle("Chọn ảnh mới");
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Ảnh (JPEG, PNG, BMP, GIF)", "*.jpg", "*.jpeg", "*.png", "*.bmp", "*.gif"),
                new FileChooser.ExtensionFilter("Tất cả", "*.*"));
        File f = fc.showOpenDialog(photoButton.getScene().getWindow());
        if (f == null) {
            return;
        }
        String memberId = c.member() == null ? null : c.member().memberId();
        ctx.run(() -> {
            byte[] jpeg = PhotoResizer.toCardJpeg(f.toPath());
            ctx.flows().replacePhoto(jpeg);
            ProfileCheck refreshed = memberId == null ? ctx.flows().checkProfile() : ctx.flows().checkProfile(memberId);
            List<Loan> loans = refreshed.member() == null ? List.of() : ctx.api().memberLoans(refreshed.member().memberId());
            List<Fine> fines = refreshed.member() == null ? List.of() : ctx.api().memberFines(refreshed.member().memberId());
            return new LoadedProfile(refreshed, loans, fines);
        }, r -> {
            show(r);
            Ui.status(message, "Đã thay ảnh trên thẻ (" + r.check().photo().length + " byte).", true);
        }, e -> Ui.status(message, "Thay ảnh thất bại: " + Ui.message(e), false));
    }
}
