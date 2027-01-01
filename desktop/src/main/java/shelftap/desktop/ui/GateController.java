package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Label;
import shelftap.desktop.api.FakeLibraryApi;


/**
 * The book gate at the library door (SHELFTAP_MODE=gate, SPEC.md §6.3): each book carried out is scanned and the server
 * says whether it was handed over ({@code GET /api/gate/{tagId}}, device key {@code X-Gate-Key}). The key comes from
 * {@code shelftap.gate.key} / {@code SHELFTAP_GATE_KEY}. No card and no member data are involved.
 */
public class GateController {
    private final AppContext ctx;
    private final String gateKey;

    @FXML private javafx.scene.control.Button bookButton;
    @FXML private Label bookResult;
    @FXML private Label bookDetail;

    public GateController(AppContext ctx) {
        this.ctx = ctx;
        this.gateKey = gateKey(ctx);
    }

    static String gateKey(AppContext ctx) {
        String v = System.getProperty("shelftap.gate.key");
        if (v == null || v.isBlank()) {
            v = System.getenv("SHELFTAP_GATE_KEY");
        }
        if ((v == null || v.isBlank()) && ctx.api() instanceof FakeLibraryApi) {
            v = "fake-gate-key"; // the in-memory server takes any non-blank key
        }
        return v;
    }

    @FXML
    private void initialize() {
        bookButton.disableProperty().bind(ctx.busy());
        if (gateKey == null || gateKey.isBlank()) {
            bookDetail.setText("Chưa cấu hình khóa thiết bị cổng: đặt SHELFTAP_GATE_KEY giống máy chủ.");
        }
    }

    /** The anti-theft side of the door (SPEC.md §6.3): a book may leave only after a librarian handed it over. */
    @FXML
    private void onCheckBook() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            return tagId == null ? null : java.util.Map.entry(tagId, ctx.memberSession().bookMayLeave(gateKey, tagId));
        }, answer -> {
            if (answer == null) {
                return;
            }
            boolean ok = answer.getValue();
            showBook(ok, ok ? "CHO QUA" : "BÁO ĐỘNG", ok ? "Sách đã được thủ thư giao." : "Sách chưa được giao mượn.");
        }, e -> showBook(false, "BÁO ĐỘNG", "Không kiểm tra được: " + Ui.message(e)));
    }

    private void showBook(boolean ok, String headline, String text) {
        bookResult.setText(headline);
        bookResult.getStyleClass().removeAll("gate-allowed", "gate-denied");
        bookResult.getStyleClass().add(ok ? "gate-allowed" : "gate-denied");
        bookDetail.setText(text);
        if (!ok) {
            java.awt.Toolkit.getDefaultToolkit().beep();
        }
    }
}
