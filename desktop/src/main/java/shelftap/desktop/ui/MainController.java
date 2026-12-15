package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.StaffSession;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.SimulatedCard;

/**
 * Main window: top bar (librarian, simulated-card bar, logout), the librarian tabs, and the card status bar
 * (C8: card ID, state, tries left, PIN verified), refreshed after every background job.
 */
public class MainController {
    private final AppContext ctx;

    @FXML private Label staffLabel;
    @FXML private Button reinsertButton;
    @FXML private Button logoutButton;
    @FXML private Label cardLabel;
    @FXML private Label sessionLabel;
    @FXML private ProgressIndicator busyIndicator;
    @FXML private Label backendLabel;
    @FXML private TabPane tabs;
    @FXML private Tab catalogTab;
    @FXML private Tab finesTab;
    @FXML private Tab reportsTab;
    @FXML private Tab adminTab;
    @FXML private CatalogController catalogPaneController;
    @FXML private FinesController finesPaneController;
    @FXML private ReportsController reportsPaneController;
    @FXML private AdminController adminPaneController;

    public MainController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        staffLabel.setText(ctx.api().currentStaff()
                .map(StaffSession::username)
                .map(u -> "Thủ thư: " + u)
                .orElse("Chưa đăng nhập"));
        boolean simulated = ctx.card() instanceof SimulatedCard;
        reinsertButton.disableProperty().bind(ctx.busy());
        logoutButton.disableProperty().bind(ctx.busy());
        busyIndicator.visibleProperty().bind(ctx.busy());
        backendLabel.setText((simulated ? "Thẻ giả lập" : "Đầu đọc thẻ") + " · "
                + (ctx.api() instanceof FakeLibraryApi ? "máy chủ giả lập" : "máy chủ thật"));

        ctx.cardStatus().addListener((obs, old, s) -> show(s));
        ctx.cardStatusError().addListener((obs, old, e) -> show(ctx.cardStatus().get()));
        show(ctx.cardStatus().get());
        ctx.refreshCardStatus();

        // Each data tab loads when first shown, so logging in does not read (and audit) every list.
        catalogTab.setOnSelectionChanged(e -> shown(catalogTab, catalogPaneController::onShown));
        finesTab.setOnSelectionChanged(e -> shown(finesTab, finesPaneController::onShown));
        reportsTab.setOnSelectionChanged(e -> shown(reportsTab, reportsPaneController::onShown));
        adminTab.setOnSelectionChanged(e -> shown(adminTab, adminPaneController::onShown));
        ctx.requestedTab().addListener((obs, old, id) -> {
            if (id != null) {
                tabs.getTabs().stream().filter(t -> id.equals(t.getId())).findFirst()
                        .ifPresent(t -> tabs.getSelectionModel().select(t));
                ctx.requestedTab().set(null);
            }
        });
        // The Admin tab exists only for an ADMIN, as the server says (GET /api/staff/me), not as a client claim.
        tabs.getTabs().remove(adminTab);
        ctx.run(() -> ctx.api().staffMe(), me -> {
            if (me.isAdmin() && !tabs.getTabs().contains(adminTab)) {
                tabs.getTabs().add(adminTab);
            }
        }, e -> {
            // no answer or no permission: the tab stays hidden
        });
    }

    private static void shown(Tab tab, Runnable onShown) {
        if (tab.isSelected()) {
            onShown.run();
        }
    }

    private void show(CardStatus s) {
        cardLabel.getStyleClass().remove("status-blocked");
        if (s == null) {
            String err = ctx.cardStatusError().get();
            cardLabel.setText("Thẻ: " + (err == null ? "đang đọc..." : "không đọc được (" + err + ")"));
            sessionLabel.setText("");
            return;
        }
        cardLabel.setText("Thẻ: " + Ui.describe(s));
        if (s.state() == CardStatus.State.BLOCKED) {
            cardLabel.getStyleClass().add("status-blocked");
        }
        sessionLabel.setText(s.state() == CardStatus.State.BLANK ? ""
                : "PIN: " + (s.pinOk() ? "đã xác thực" : "chưa xác thực")
                + (s.adminOk() ? " · Quyền quản trị: có" : "")
                + (s.photoComplete() ? " · Có ảnh" : " · Chưa có ảnh"));
    }

    @FXML
    private void onReinsert() {
        ctx.reinsertCard(null);
    }

    @FXML
    private void onLogout() {
        ctx.selectedMember().set(null);
        ctx.runVoid(() -> {
            try {
                ctx.memberSession().logout();
            } catch (RuntimeException ignored) {
                // best effort
            }
            try {
                ctx.card().reinsert(); // end any PIN/admin session on the card
            } catch (RuntimeException ignored) {
                // no card: nothing to end
            }
            ctx.api().logout();
        }, () -> {
            ctx.cardGeneration().set(ctx.cardGeneration().get() + 1);
            ctx.showAfterLogout();
        }, e -> {
            Ui.showError(e);
            ctx.showAfterLogout();
        });
    }
}
