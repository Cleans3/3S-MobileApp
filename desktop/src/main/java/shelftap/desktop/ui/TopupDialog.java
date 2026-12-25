package shelftap.desktop.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import shelftap.desktop.api.Topup;

import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * "Nạp tiền bằng QR": pick an amount, create the top-up, show its QR, then poll the status every 2 seconds. The
 * payment is simulated (no payment gateway): the "Giả lập đã chuyển khoản" button calls the dev confirm endpoint.
 * Polling and the countdown stop when the dialog closes. Card and network calls run through {@link AppContext}.
 */
public final class TopupDialog {
    public static final long[] QUICK_AMOUNTS = {50_000, 100_000, 200_000, 500_000};
    private static final int QR_SCALE = 6;

    private final AppContext ctx;
    private final Consumer<Topup> onPaid;
    private final Runnable onClosed;
    private final Stage stage = new Stage();
    private final TextField customField = new TextField();
    private final Label message = new Label();
    private final VBox pickBox = new VBox(10);
    private final VBox quickBox = new VBox(10);
    private final Label pickTitle = new Label("Chọn số tiền cần nạp");
    private final VBox qrBox = new VBox(10);
    private final ImageView qrView = new ImageView();
    private final Label amountLabel = new Label();
    private final Label countdownLabel = new Label();
    private final Label stateLabel = new Label();
    private final Button simulateButton = new Button("Giả lập đã chuyển khoản");
    private final Timeline poller = new Timeline();
    private final Timeline clock = new Timeline();
    private Topup topup;
    private boolean finished;

    private TopupDialog(AppContext ctx, Window owner, Consumer<Topup> onPaid, Runnable onClosed) {
        this.ctx = ctx;
        this.onPaid = onPaid;
        this.onClosed = onClosed;
        stage.setTitle("Nạp tiền bằng QR");
        stage.initModality(Modality.APPLICATION_MODAL);
        if (owner != null) {
            stage.initOwner(owner);
        }
        build();
        stage.setOnHidden(e -> {
            stopTimers();
            onClosed.run();
        });
    }

    /**
     * Opens the dialog over {@code owner}. {@code onPaid} runs on the FX thread once the top-up is PAID (after the
     * dialog closed), {@code onClosed} whenever it closes, paid or not.
     */
    public static TopupDialog open(AppContext ctx, Window owner, Consumer<Topup> onPaid, Runnable onClosed) {
        TopupDialog d = new TopupDialog(ctx, owner, onPaid, onClosed);
        d.stage.show();
        return d;
    }

    /** The same dialog for "Nạp đúng X đ để trả": the server picks the amount (what is short) and then pays the bills. */
    public static TopupDialog openSettle(AppContext ctx, Window owner, Consumer<Topup> onPaid, Runnable onClosed) {
        TopupDialog d = open(ctx, owner, onPaid, onClosed);
        d.quickBox.setVisible(false);
        d.quickBox.setManaged(false);
        d.pickTitle.setText("Nạp đúng số tiền còn thiếu");
        d.request(d.ctx.memberSession()::createSettleTopup);
        return d;
    }

    /** Closes the dialog and stops its timers (also used when the kiosk session ends). */
    public void close() {
        stage.close();
        stopTimers();
    }

    private void build() {
        pickTitle.getStyleClass().add("section");
        FlowPane quick = new FlowPane(8, 8);
        for (long amount : QUICK_AMOUNTS) {
            Button b = new Button(Ui.vnd(amount));
            b.setOnAction(e -> create(amount));
            b.getStyleClass().add("quick-amount");
            quick.getChildren().add(b);
        }
        customField.setPromptText("Số tiền khác (10.000 đến 2.000.000)");
        customField.setPrefColumnCount(20);
        Button createButton = new Button("Tạo mã QR");
        createButton.setDefaultButton(true);
        createButton.setOnAction(e -> createCustom());
        customField.setOnAction(e -> createCustom());
        HBox custom = new HBox(8, customField, createButton);
        custom.setAlignment(Pos.CENTER_LEFT);
        Button cancelButton = new Button("Hủy");
        cancelButton.setCancelButton(true);
        cancelButton.setOnAction(e -> close());
        quickBox.getChildren().addAll(quick, custom);
        pickBox.getChildren().addAll(pickTitle, quickBox, cancelButton);

        qrView.setPreserveRatio(true);
        amountLabel.getStyleClass().add("title");
        countdownLabel.getStyleClass().add("section");
        simulateButton.setOnAction(e -> simulatePayment());
        Label simHint = new Label("Thanh toán là giả lập, chỉ dùng khi thử nghiệm.");
        simHint.getStyleClass().add("hint");
        Button closeButton = new Button("Đóng");
        closeButton.setOnAction(e -> close());
        qrBox.setAlignment(Pos.CENTER);
        qrBox.getChildren().addAll(amountLabel, qrView, countdownLabel, stateLabel,
                new HBox(8, simulateButton, closeButton), simHint);
        ((HBox) qrBox.getChildren().get(4)).setAlignment(Pos.CENTER);
        qrBox.setVisible(false);
        qrBox.setManaged(false);

        message.setWrapText(true);
        VBox root = new VBox(14, pickBox, qrBox, message);
        root.setPadding(new Insets(18));
        root.setMinWidth(430);
        Scene scene = new Scene(root);
        scene.getStylesheets().add(Ui.class.getResource("app.css").toExternalForm());
        stage.setScene(scene);
    }

    private void createCustom() {
        Long amount = Ui.parseVnd(customField.getText());
        if (amount == null) {
            Ui.status(message, "Số tiền không hợp lệ.", false);
            return;
        }
        create(amount);
    }

    private void create(long amountVnd) {
        if (topup != null) {
            return;
        }
        if (amountVnd < 10_000 || amountVnd > 2_000_000) {
            Ui.status(message, "Số tiền nạp từ 10.000 đ đến 2.000.000 đ.", false);
            return;
        }
        request(() -> ctx.memberSession().createTopup(amountVnd));
    }

    private void request(Callable<Topup> create) {
        Ui.status(message, "Đang tạo mã QR...", true);
        ctx.run(create, t -> {
            if (finished) {
                return;
            }
            topup = t;
            showQr(t);
        }, e -> Ui.status(message, Ui.message(e), false));
    }

    private void showQr(Topup t) {
        try {
            qrView.setImage(QrImage.render(t.qrPayload(), QR_SCALE));
        } catch (IllegalArgumentException e) {
            Ui.status(message, Ui.message(e), false);
            return;
        }
        amountLabel.setText("Số tiền: " + Ui.vnd(t.amountVnd()));
        pickBox.setVisible(false);
        pickBox.setManaged(false);
        qrBox.setVisible(true);
        qrBox.setManaged(true);
        stage.sizeToScene();
        message.setText("");
        stateLabel.setText("Đang chờ thanh toán...");
        updateCountdown();
        clock.getKeyFrames().setAll(new KeyFrame(Duration.seconds(1), e -> updateCountdown()));
        clock.setCycleCount(Timeline.INDEFINITE);
        clock.play();
        poller.getKeyFrames().setAll(new KeyFrame(Duration.seconds(2), e -> pollStatus()));
        poller.setCycleCount(Timeline.INDEFINITE);
        poller.play();
    }

    private void updateCountdown() {
        if (topup == null || finished) {
            return;
        }
        long left = Math.max(0, java.time.Duration.between(Instant.now(), topup.expiresAt()).getSeconds());
        countdownLabel.setText(String.format("Còn %02d:%02d", left / 60, left % 60));
    }

    private void pollStatus() {
        Topup t = topup;
        if (t == null || finished) {
            return;
        }
        ctx.poll(() -> ctx.memberSession().topupStatus(t.topupId()), latest -> {
            if (latest != null) {
                handle(latest);
            }
        });
    }

    private void simulatePayment() {
        Topup t = topup;
        if (t == null || finished) {
            return;
        }
        simulateButton.setDisable(true);
        ctx.run(() -> ctx.memberSession().devConfirmTopup(t.topupId()), this::handle, e -> {
            simulateButton.setDisable(false);
            Ui.status(stateLabel, Ui.message(e), false);
        });
    }

    /** Reacts to a status answer: PAID closes the dialog, EXPIRED ends the wait. */
    private void handle(Topup latest) {
        if (finished) {
            return;
        }
        if (latest.isPaid()) {
            finished = true;
            stopTimers();
            stage.close();
            onPaid.accept(latest);
        } else if (latest.isExpired()) {
            finished = true;
            stopTimers();
            simulateButton.setDisable(true);
            countdownLabel.setText("Hết hạn");
            Ui.status(stateLabel, "Mã QR đã hết hạn. Vui lòng đóng hộp thoại và tạo mã mới.", false);
        }
    }

    private void stopTimers() {
        poller.stop();
        clock.stop();
        finished = true;
    }
}
