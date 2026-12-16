package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PhotoResizer;
import shelftap.desktop.util.PinRules;

import java.io.File;
import java.util.List;

/**
 * Issue a card (mo-ta-bai-toan §9.1): pick the member, pick a photo (resized to ≤ 8 KB), the member types the PIN twice,
 * then {@link CardFlows#issue}: POST /api/cards, ISSUE, UPDATE PROFILE, photo. Needs a BLANK card.
 */
public class IssueController {
    private final AppContext ctx;

    @FXML private Label cardInfo;
    @FXML private TextField searchField;
    @FXML private Button searchButton;
    @FXML private ListView<MemberSummary> memberList;
    @FXML private Label selectedLabel;
    @FXML private ImageView photoView;
    @FXML private Button photoButton;
    @FXML private Label photoInfo;
    @FXML private PasswordField pin1;
    @FXML private PasswordField pin2;
    @FXML private Button issueButton;
    @FXML private Label message;

    private byte[] photoJpeg;

    public IssueController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        memberList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(MemberSummary m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : m.fullName() + "  ·  " + m.email() + "  ·  CCCD " + Ui.orDash(m.cccdMasked())
                        + "  ·  " + CardFlows.memberTypeLabel(m.memberType()));
            }
        });
        memberList.getSelectionModel().selectedItemProperty().addListener((obs, o, m) -> showSelected(m));
        ctx.selectedMember().addListener((obs, o, m) -> {
            if (m != null) {
                useMember(m);
            }
        });
        if (ctx.selectedMember().get() != null) {
            useMember(ctx.selectedMember().get());
        }
        Ui.digitsOnly(pin1, PinRules.LENGTH);
        Ui.digitsOnly(pin2, PinRules.LENGTH);
        searchButton.disableProperty().bind(ctx.busy());
        photoButton.disableProperty().bind(ctx.busy());
        issueButton.disableProperty().bind(ctx.busy());
        ctx.cardStatus().addListener((obs, o, s) -> showCard(s));
        showCard(ctx.cardStatus().get());
        showSelected(null);
    }

    private void showCard(CardStatus s) {
        if (s == null) {
            Ui.status(cardInfo, "Chưa đọc được thẻ trong đầu đọc.", false);
        } else if (s.state() == CardStatus.State.BLANK) {
            Ui.status(cardInfo, "Thẻ trong đầu đọc: thẻ trắng, sẵn sàng phát hành.", true);
        } else {
            Ui.status(cardInfo, "Thẻ trong đầu đọc đã được phát hành (" + Ui.describe(s)
                    + "). Bấm \"Thẻ trắng mới\" ở thanh trên để lấy thẻ trắng.", false);
        }
    }

    private void useMember(MemberSummary m) {
        if (!memberList.getItems().contains(m)) {
            memberList.getItems().add(0, m);
        }
        memberList.getSelectionModel().select(m);
    }

    private void showSelected(MemberSummary m) {
        if (m == null) {
            Ui.status(selectedLabel, "Chưa chọn thành viên (tìm ở đây hoặc chọn ở tab Thành viên).", false);
        } else {
            Ui.status(selectedLabel, "Phát hành cho: " + m.fullName() + " (" + m.email() + ")", true);
        }
    }

    @FXML
    private void onSearch() {
        String q = searchField.getText() == null ? "" : searchField.getText().strip();
        ctx.run(() -> ctx.api().searchMembers(q), (List<MemberSummary> items) -> {
            memberList.getItems().setAll(items);
            if (items.size() == 1) {
                memberList.getSelectionModel().selectFirst();
            }
            if (items.isEmpty()) {
                Ui.status(selectedLabel, "Không tìm thấy thành viên nào.", false);
            }
        }, e -> Ui.status(selectedLabel, Ui.message(e), false));
    }

    @FXML
    private void onChoosePhoto() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Chọn ảnh thành viên");
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Ảnh (JPEG, PNG, BMP, GIF)", "*.jpg", "*.jpeg", "*.png", "*.bmp", "*.gif"),
                new FileChooser.ExtensionFilter("Tất cả", "*.*"));
        File f = fc.showOpenDialog(photoButton.getScene().getWindow());
        if (f == null) {
            return;
        }
        ctx.run(() -> PhotoResizer.toCardJpeg(f.toPath()), jpeg -> {
            photoJpeg = jpeg;
            photoView.setImage(Ui.image(jpeg));
            Ui.status(photoInfo, f.getName() + ": đã nén còn " + jpeg.length + " byte.", true);
        }, e -> {
            photoJpeg = null;
            photoView.setImage(null);
            Ui.status(photoInfo, Ui.message(e), false);
        });
    }

    @FXML
    private void onIssue() {
        MemberSummary m = memberList.getSelectionModel().getSelectedItem();
        String p1 = pin1.getText();
        String p2 = pin2.getText();
        pin1.clear();
        pin2.clear();
        if (m == null) {
            Ui.status(message, "Chưa chọn thành viên.", false);
            return;
        }
        String weak = PinRules.problem(p1, p2);
        if (weak != null) {
            Ui.status(message, weak + " Mời thành viên nhập lại.", false);
            pin1.requestFocus();
            return;
        }
        CardStatus s = ctx.cardStatus().get();
        if (s != null && s.state() != CardStatus.State.BLANK) {
            Ui.status(message, "Thẻ không phải thẻ trắng. Bấm \"Thẻ trắng mới\" rồi thử lại.", false);
            return;
        }
        if (photoJpeg == null && !Ui.confirm("Chưa chọn ảnh. Phát hành thẻ không có ảnh?")) {
            return;
        }
        byte[] photo = photoJpeg;
        Ui.status(message, "Đang phát hành thẻ...", true);
        ctx.run(() -> ctx.flows().issue(m.memberId(), p1, p2, photo), r -> {
            Ui.status(message, "Phát hành thành công thẻ " + r.cardId() + " cho " + r.profile().fullName()
                    + (r.photoBytes() > 0 ? " (ảnh " + r.photoBytes() + " byte)" : " (không có ảnh)")
                    + ". Hạn thẻ " + Ui.date(r.profile().cardExpiry()) + ". "
                    + (r.publicKeyRegistered() ? "Đã đăng ký khóa công khai của thẻ lên máy chủ."
                    : r.publicKeyProblem()), true);
            photoJpeg = null;
            photoView.setImage(null);
            photoInfo.setText("Ảnh được tự động thu nhỏ và nén JPEG xuống tối đa 8 KB.");
            ctx.serverDataChanged();
        }, e -> {
            Ui.status(message, "Phát hành thất bại: " + Ui.message(e), false);
            ctx.serverDataChanged();
        });
    }
}
