package shelftap.desktop.ui;

import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.StaffSession;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.SimulatedCard;

import java.util.List;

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
    @FXML private ToggleButton navMembers;
    @FXML private ToggleButton navIssue;
    @FXML private ToggleButton navUnlock;
    @FXML private ToggleButton navProfile;
    @FXML private ToggleButton navCirculation;
    @FXML private ToggleButton navTickets;
    @FXML private Label adminCaption;
    @FXML private ToggleButton navStaff;
    @FXML private Node paneStaff;
    @FXML private ToggleButton navCatalog;
    @FXML private ToggleButton navReports;
    @FXML private ToggleButton navAdmin;
    @FXML private Node paneCatalog;
    @FXML private Node paneReports;
    @FXML private Node paneAdmin;
    @FXML private Node paneMembers;
    @FXML private Node paneIssue;
    @FXML private Node paneUnlock;
    @FXML private Node paneProfile;
    @FXML private Node paneCirculation;
    @FXML private Node paneTickets;

    public MainController(AppContext ctx) {
        this.ctx = ctx;
    }

    /** "Quản trị viên: admin" or "Thủ thư: librarian": the role decides what the desk may do (phân quyền). */
    static String staffText(StaffSession st) {
        return (shelftap.desktop.api.LibraryApi.ROLE_ADMIN.equals(st.role()) ? "Quản trị viên: " : "Thủ thư: ") + st.username();
    }

        @FXML
    private void initialize() {
        staffLabel.setText(ctx.api().currentStaff()
                .map(MainController::staffText)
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

        initNavigation();
    }

    private void initNavigation() {
        // Same order as the sidebar, so Ctrl+1..6 (Phiếu mượn is last, so the DeskPane order stays) follows what the librarian sees.
        List<ToggleButton> buttons = new java.util.ArrayList<>(List.of(navMembers, navCirculation, navIssue, navUnlock, navProfile, navTickets, navCatalog, navReports));
        List<Node> panes = new java.util.ArrayList<>(List.of(paneMembers, paneCirculation, paneIssue, paneUnlock, paneProfile, paneTickets, paneCatalog, paneReports));
        boolean admin = ctx.api().currentStaff()
                .map(st -> shelftap.desktop.api.LibraryApi.ROLE_ADMIN.equals(st.role())).orElse(false);
        for (Node n : List.of(adminCaption, navStaff, navAdmin)) {
            n.setVisible(admin);
            n.setManaged(admin);
        }
        for (Node pane : List.of(paneStaff, paneAdmin)) {
            pane.setVisible(false);
            pane.setManaged(false);
        }
        if (admin) {
            buttons.add(navStaff);
            panes.add(paneStaff);
            buttons.add(navAdmin);
            panes.add(paneAdmin);
        }
        ToggleGroup group = new ToggleGroup();
        for (int i = 0; i < buttons.size(); i++) {
            ToggleButton b = buttons.get(i);
            Node p = panes.get(i);
            b.setToggleGroup(group);
            b.setOnAction(e -> {
                if (!b.isSelected()) {
                    b.setSelected(true);
                }
                showPane(panes, p);
            });
        }
        navMembers.setSelected(true);
        showPane(panes, paneMembers);

        ctx.setDeskNavigator(pane -> {
            int i = pane.ordinal(); // DeskPane has the sidebar order
            buttons.get(i).setSelected(true);
            showPane(panes, panes.get(i));
        });
        for (int i = 0; i < buttons.size(); i++) {
            if (i < 9) buttons.get(i).setTooltip(new javafx.scene.control.Tooltip("Ctrl+" + (i + 1)));
        }
        navMembers.sceneProperty().addListener((obs, old, scene) -> {
            if (scene == null) {
                return;
            }
            for (int i = 0; i < Math.min(9, buttons.size()); i++) {
                ToggleButton b = buttons.get(i);
                scene.getAccelerators().put(new javafx.scene.input.KeyCodeCombination(
                        javafx.scene.input.KeyCode.getKeyCode(String.valueOf(i + 1)),
                        javafx.scene.input.KeyCombination.SHORTCUT_DOWN), b::fire);
            }
        });
    }

    private static void showPane(List<Node> panes, Node active) {
        for (Node p : panes) {
            boolean on = p == active;
            p.setVisible(on);
            p.setManaged(on);
        }
    }

    private void show(CardStatus s) {
        cardLabel.getStyleClass().remove("status-blocked");
        if (s == null) {
            String err = ctx.cardStatusError().get();
            cardLabel.setText(err == null ? "Đang đọc..." : "Không đọc được (" + err + ")");
            sessionLabel.setText("");
            return;
        }
        cardLabel.setText(Ui.describe(s));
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
