package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.util.PhotoResizer;

import java.io.File;
import java.util.List;

/**
 * Issue a card (mo-ta-bai-toan §9.1): pick the member, pick a photo (resized to ≤ 8 KB), then {@link CardFlows#issue}:
 * POST /api/cards, ISSUE with the default PIN 000000, UPDATE PROFILE, photo. The default PIN is shown once; the card makes
 * the member change it at first use (card-spec v3 §3). Needs a BLANK card.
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
    @FXML private Label defaultPinLabel;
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
                setText(empty || m == null ? null : m.fullName() + "  ·  " + m.email() + "  ·  CCCD " + m.cccdMasked()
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
                    + "). Bấm \"Thẻ trắng mới\" ở thanh Chế độ giả lập phía dưới để lấy thẻ trắng.", false);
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
        defaultPinLabel.setText("––––––");
        if (m == null) {
            Ui.status(message, "Chưa chọn thành viên.", false);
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
        ctx.run(() -> ctx.flows().issue(m.memberId(), photo), r -> {
            defaultPinLabel.setText(r.defaultPin());
            Ui.status(message, "Phát hành thành công thẻ " + r.cardId() + " cho " + r.profile().fullName()
                    + (r.photoBytes() > 0 ? " (ảnh " + r.photoBytes() + " byte)" : " (không có ảnh)")
                    + ". Hạn thẻ " + Ui.date(r.profile().cardExpiry()) + ". "
                    + (r.publicKeyRegistered() ? "Đã đăng ký khóa công khai của thẻ lên máy chủ."
                    : r.publicKeyProblem()) + " Đưa PIN mặc định cho thành viên: lần đầu dùng phải đổi PIN.", true);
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
