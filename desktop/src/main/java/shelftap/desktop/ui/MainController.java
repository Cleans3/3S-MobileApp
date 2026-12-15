package shelftap.desktop.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.event.EventHandler;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.PasswordField;
import javafx.scene.input.InputEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.Duration;
import shelftap.desktop.util.IdleLock;
import java.time.Clock;
import java.util.List;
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

    @FXML private BorderPane root;
    @FXML private Button changePasswordButton;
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

    private final Clock clock = Clock.systemUTC();
    private final IdleLock idle = new IdleLock(IdleLock.configured(), clock);
    private final Timeline idleTicker = new Timeline();
    private final EventHandler<InputEvent> activity = e -> idle.touch();
    private Scene watchedScene;
    /** What the window held before the lock replaced it; null while unlocked. */
    private Node[] unlocked;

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
        changePasswordButton.disableProperty().bind(ctx.busy());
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
        root.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) {
                startIdleLock(scene);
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

    // ---- Desk idle lock (S13) ----

    private void startIdleLock(Scene scene) {
        watchedScene = scene;
        idle.touch();
        scene.addEventFilter(InputEvent.ANY, activity);
        idleTicker.getKeyFrames().add(new KeyFrame(Duration.seconds(5), e -> checkIdle()));
        idleTicker.setCycleCount(Timeline.INDEFINITE);
        idleTicker.play();
    }

    private void stopIdleLock() {
        idleTicker.stop();
        if (watchedScene != null) {
            watchedScene.removeEventFilter(InputEvent.ANY, activity);
            watchedScene = null;
        }
    }

    private void checkIdle() {
        if (!Ui.isActive(root)) {
            if (root.getScene() != null) {
                stopIdleLock(); // the stage moved on (logout)
            }
            return;
        }
        if (unlocked == null && idle.expired()) {
            lock();
        }
    }

    /**
     * Replaces the window by the lock screen and closes every dialog still open (their windows are not watched for
     * input and would otherwise keep showing what they hold). The server session stays; the password is checked with
     * {@code POST /api/staff/reauth}.
     */
    private void lock() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w.isShowing() && w != watchedScene.getWindow()) {
                w.hide();
            }
        }
        Label title = new Label("Phiên làm việc đã khóa do không hoạt động " + idle.timeout().toMinutes() + " phút.");
        title.getStyleClass().add("section");
        Label who = new Label(ctx.api().currentStaff().map(StaffSession::username).orElse(""));
        PasswordField password = new PasswordField();
        password.setPromptText("Nhập lại mật khẩu để mở khóa");
        password.setMaxWidth(320);
        Label message = new Label();
        Button open = new Button("Mở khóa");
        open.setDefaultButton(true);
        Button logout = new Button("Đăng xuất");
        open.disableProperty().bind(ctx.busy());
        Runnable tryUnlock = () -> {
            String pw = password.getText();
            password.clear();
            if (pw == null || pw.isEmpty()) {
                Ui.status(message, "Vui lòng nhập mật khẩu.", false);
                return;
            }
            ctx.runVoid(() -> ctx.api().reauth(pw), this::unlock, e -> {
                Ui.status(message, Ui.message(e), false);
                password.requestFocus();
            });
        };
        open.setOnAction(e -> tryUnlock.run());
        password.setOnAction(e -> tryUnlock.run());
        logout.setOnAction(e -> onLogout());
        VBox box = lockBox(title, who, password, open, logout, message);
        unlocked = new Node[] {root.getTop(), root.getCenter(), root.getBottom()};
        root.setTop(null);
        root.setBottom(null);
        root.setCenter(box);
        Platform.runLater(password::requestFocus);
    }

    /** The lock screen's content: everything centred, the two buttons in a row under the password field. */
    static VBox lockBox(Label title, Label who, PasswordField password, Button open, Button logout, Label message) {
        HBox buttons = new HBox(8, open, logout);
        buttons.setAlignment(Pos.CENTER);
        VBox box = new VBox(12, title, who, password, buttons, message);
        box.setAlignment(Pos.CENTER);
        return box;
    }

    private void unlock() {
        root.setTop(unlocked[0]);
        root.setCenter(unlocked[1]);
        root.setBottom(unlocked[2]);
        unlocked = null;
        idle.touch();
    }

    @FXML
    private void onChangePassword() {
        Dialogs.changePassword(false, null).ifPresent(c -> ctx.runVoid(
                () -> ctx.api().changeOwnPassword(c.current(), c.next()),
                () -> Ui.showInfo("Đã đổi mật khẩu."), Ui::showError));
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
        stopIdleLock();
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
