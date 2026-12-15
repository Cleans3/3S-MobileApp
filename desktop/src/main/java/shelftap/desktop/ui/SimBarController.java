package shelftap.desktop.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.util.Duration;
import shelftap.desktop.card.SimulatedCard;

/**
 * "Giả lập" bar: put the simulated card in the reader, take it out, or swap in a new blank one. Shown only when the
 * card service is a simulator ({@code SHELFTAP_CARD=sim} or {@code fake}); with a real reader it is hidden.
 * The last button hands the simulated card to the other station in the same process: "Sang kiosk" on the librarian
 * screens, "Về máy thủ thư" on the kiosk ones (the kiosk itself has no librarian login, S13; a real reader never shows this).
 */
public class SimBarController {
    static final String DESK_TO_KIOSK = "Sang kiosk";
    static final String KIOSK_TO_DESK = "Về máy thủ thư";

    private final AppContext ctx;

    @FXML private HBox bar;
    @FXML private Button insertButton;
    @FXML private Button removeButton;
    @FXML private Button blankButton;
    @FXML private Button stationButton;

    private final Timeline refresher = new Timeline();

    public SimBarController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        boolean simulated = ctx.card() instanceof SimulatedCard;
        // Not reachable by Tab: Return on the waiting screen must not land on one of these (it once wiped the card).
        for (Button b : new Button[] {insertButton, removeButton, blankButton, stationButton}) {
            b.setFocusTraversable(false);
        }
        bar.setVisible(simulated);
        bar.setManaged(simulated);
        if (!simulated) {
            return;
        }
        blankButton.disableProperty().bind(ctx.busy());
        stationButton.disableProperty().bind(ctx.busy());
        stationButton.textProperty().bind(javafx.beans.binding.Bindings.when(ctx.kioskScreen())
                .then(KIOSK_TO_DESK).otherwise(DESK_TO_KIOSK));
        refreshButtons();
        refresher.getKeyFrames().add(new KeyFrame(Duration.millis(500), e -> {
            if (Ui.isActive(bar)) {
                refreshButtons();
            } else if (bar.getScene() != null) {
                refresher.stop(); // the stage moved on to another screen
            }
        }));
        refresher.setCycleCount(Timeline.INDEFINITE);
        bar.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) {
                refresher.play();
            } else {
                refresher.stop();
            }
        });
    }

    private void refreshButtons() {
        boolean present = ctx.card().isPresent();
        insertButton.setDisable(present);
        removeButton.setDisable(!present);
    }

    @FXML
    private void onInsert() {
        if (ctx.card() instanceof SimulatedCard sim) {
            sim.setPresent(true);
            cardChanged();
        }
    }

    @FXML
    private void onRemove() {
        if (ctx.card() instanceof SimulatedCard sim) {
            sim.setPresent(false);
            cardChanged();
        }
    }

    @FXML
    private void onNewBlank() {
        if (!(ctx.card() instanceof SimulatedCard sim)) {
            return;
        }
        // Always asked, card in the reader or not: the simulated card is wiped either way.
        if (!Ui.confirm("Bỏ thẻ giả lập hiện tại và cắm một thẻ trắng mới?\n"
                + "Mọi dữ liệu trên thẻ hiện tại (PIN, hồ sơ, ảnh) sẽ mất; dòng thẻ trên máy chủ vẫn còn.")) {
            return;
        }
        ctx.runVoid(() -> {
            try {
                ctx.memberSession().logout();
            } catch (RuntimeException ignored) {
                // always replace the card
            }
            sim.newBlankCard();
            sim.setPresent(true);
        }, this::cardChanged, Ui::showError);
    }

    @FXML
    private void onSwitchStation() {
        if (ctx.simulated()) {
            ctx.switchStation();
        }
    }

    private void cardChanged() {
        refreshButtons();
        ctx.cardGeneration().set(ctx.cardGeneration().get() + 1);
        ctx.refreshCardStatus();
    }
}
