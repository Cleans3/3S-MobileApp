package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.CardFlows.FieldDiff;
import shelftap.desktop.ui.flow.CardFlows.ProfileCheck;
import shelftap.desktop.util.PhotoResizer;
import shelftap.desktop.util.PinRules;

import java.io.File;
import java.util.function.Function;

/**
 * Card profile vs database (C5 read, C6 rewrite, C9 replace photo). Needs the member's PIN; the member record is
 * found by {@link CardFlows#checkProfile()} (CCCD on the card + member-code prefix) or picked in the Members tab.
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

    private ProfileCheck check;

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
        readButton.disableProperty().bind(ctx.busy());
        pickButton.disableProperty().bind(ctx.busy());
        rewriteButton.setDisable(true);
        photoButton.setDisable(true);
        ctx.busy().addListener((obs, o, b) -> updateButtons());
        ctx.cardGeneration().addListener((obs, o, n) -> clear("Thẻ đã được rút ra; đọc lại để tiếp tục."));
    }

    private static void col(TableColumn<FieldDiff, String> c, Function<FieldDiff, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
    }

    private void updateButtons() {
        boolean busy = ctx.busy().get();
        rewriteButton.setDisable(busy || check == null || check.expected() == null);
        photoButton.setDisable(busy || check == null);
    }

    private void clear(String text) {
        check = null;
        diffTable.getItems().clear();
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
            return memberId == null ? ctx.flows().checkProfile() : ctx.flows().checkProfile(memberId);
        }, this::show, e -> {
            clear("");
            Ui.status(message, Ui.message(e), false);
        });
    }

    private void show(ProfileCheck c) {
        check = c;
        diffTable.getItems().setAll(c.diffs());
        photoView.setImage(Ui.image(c.photo()));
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
            return ctx.flows().checkProfile(memberId);
        }, r -> {
            show(r);
            Ui.status(message, "Đã ghi lại hồ sơ lên thẻ. " + message.getText(), r.allMatch());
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
            return memberId == null ? ctx.flows().checkProfile() : ctx.flows().checkProfile(memberId);
        }, r -> {
            show(r);
            Ui.status(message, "Đã thay ảnh trên thẻ (" + r.photo().length + " byte).", true);
        }, e -> Ui.status(message, "Thay ảnh thất bại: " + Ui.message(e), false));
    }
}
