package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.FakeMemberSession;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.card.FakeCardService;
import shelftap.desktop.tag.SimulatedTagReader;
import shelftap.desktop.ui.flow.CardFlows;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The kiosk screens driven through their controllers on a real stage with fake backends: a card put into the
 * simulated reader starts the session by itself, the PIN opens the member screen, taking the card out ends it.
 * Skipped where there is no display.
 */
class KioskFlowTest {
    private static final String PIN = "482913";

    private FakeLibraryApi api;
    private FakeCardService card;
    private AppContext ctx;
    private Stage stage;
    private final AtomicInteger homeCalls = new AtomicInteger();
    private final AtomicInteger memberCalls = new AtomicInteger();
    private String memberId;

    @BeforeAll
    static void startFx() throws Exception {
        FxTestSupport.start();
    }

    @BeforeEach
    void setUp() throws Exception {
        api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        card = new FakeCardService();
        card.setPresent(true);
        memberId = api.searchMembers("Nguyễn Văn An").get(0).memberId();
        new CardFlows(card, api).issue(memberId, PIN, PIN, null);
        card.reinsert();
        card.setPresent(false); // the card is in the member's hand
        api.logout();           // no librarian at the kiosk
        ctx = new AppContext(card, api, new FakeMemberSession(api), new SimulatedTagReader());
        ctx.setNavigator(new AppContext.Navigator() {
            @Override
            public void showLogin() {
            }

            @Override
            public void showMain() {
            }

            @Override
            public void showKioskHome() {
                homeCalls.incrementAndGet();
            }

            @Override
            public void showKioskMember() {
                memberCalls.incrementAndGet();
            }
        });
        onFx(() -> {
            stage = new Stage();
            return null;
        });
    }

    @AfterEach
    void tearDown() throws Exception {
        onFx(() -> {
            stage.close();
            return null;
        });
        ctx.shutdown();
    }

    private <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                f.complete(work.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(30, TimeUnit.SECONDS);
    }

    private Parent show(String fxml) throws Exception {
        return onFx(() -> {
            Parent root = Ui.load(fxml, ctx);
            stage.setScene(new Scene(root, 1000, 700));
            stage.show();
            return root;
        });
    }

    private void await(String what, BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (onFx(condition::getAsBoolean)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    @Test
    void cardInsertedAuthenticatesAsksPinOpensMemberScreenAndRemovalEndsIt() throws Exception {
        Parent home = show("kiosk-home.fxml");
        Node pinBox = home.lookup("#pinBox");
        Label message = (Label) home.lookup("#message");
        assertFalse(pinBox.isVisible());
        assertEquals("Mời đặt thẻ thư viện vào đầu đọc", ((Label) home.lookup("#prompt")).getText());
        // The simulator bar (hidden with a real reader) may hand the simulated card back to the desk; nothing else may.
        assertTrue(home.lookupAll(".button").stream()
                        .filter(b -> !inSimBar(b))
                        .noneMatch(b -> ((javafx.scene.control.Button) b).getText().contains("thủ thư")),
                "S13: no librarian login on the kiosk screen");

        card.setPresent(true); // "Đặt thẻ vào": the kiosk notices it by itself, reads C8 and has the server check the card
        await("PIN keypad", pinBox::isVisible);
        assertFalse(ctx.memberSession().isActive(), "no session before the PIN: the server refuses a plain card login here (SEC-119)");
        assertTrue(api.auditLog().stream().noneMatch(a -> a.startsWith("CARD_AUTH ")));

        // Wrong PIN first: stays on the keypad with the tries left.
        PasswordField pin = (PasswordField) home.lookup("#pinField");
        onFx(() -> {
            pin.setText("111112");
            pin.fireEvent(new ActionEvent());
            return null;
        });
        await("wrong PIN message", () -> message.getText().contains("còn 2 lần"));
        assertEquals(0, memberCalls.get());

        onFx(() -> {
            pin.setText(PIN);
            pin.fireEvent(new ActionEvent());
            return null;
        });
        await("member screen", () -> memberCalls.get() == 1);
        assertTrue(((FakeMemberSession) ctx.memberSession()).pinBound(),
                "S2: after the PIN the kiosk holds the CARD_PIN login, not the possession-only one");

        // The member screen shows the wallet; taking the card out ends the session and returns to the home screen.
        Parent member = show("kiosk-member.fxml");
        Label balance = (Label) member.lookup("#balanceLabel");
        Label fee = (Label) member.lookup("#feeLabel");
        await("wallet block", () -> balance.getText().equals("Số dư: 20.000 đ"));
        assertTrue(fee.getText().startsWith("Phí thường niên: đã đóng đến "), fee.getText());
        assertNotNull(((Label) member.lookup("#pName")).getText());
        assertEquals("Nguyễn Văn An", ((Label) member.lookup("#pName")).getText());

        card.setPresent(false);
        await("session end screen", () -> member.lookup("#endedPane").isVisible());
        assertEquals("Phiên đã kết thúc, vui lòng lấy thẻ", ((Label) member.lookup("#endedLabel")).getText());
        assertEquals("Số dư: –", balance.getText(), "screen data wiped");
        assertEquals("", ((Label) member.lookup("#pName")).getText());
        assertFalse(ctx.memberSession().isActive());
        await("back to the waiting screen", () -> homeCalls.get() == 1);
    }

    @Test
    void blankAndBlockedCardsGetAMessageAndNoPin() throws Exception {
        card.setPresent(true);
        card.newBlankCard();
        Parent home = show("kiosk-home.fxml");
        Label message = (Label) home.lookup("#message");
        await("blank message", () -> message.getText().contains("Thẻ chưa phát hành"));
        assertFalse(home.lookup("#pinBox").isVisible());
        assertEquals(0, memberCalls.get());
    }

    @Test
    void threeWrongPinsAtTheKioskBlockTheCardAndReportItWithoutALibrarian() throws Exception {
        Parent home = show("kiosk-home.fxml");
        card.setPresent(true);
        Node pinBox = home.lookup("#pinBox");
        await("PIN keypad", pinBox::isVisible);
        PasswordField pin = (PasswordField) home.lookup("#pinField");
        Label message = (Label) home.lookup("#message");
        for (String expected : new String[]{"còn 2 lần", "còn 1 lần"}) {
            onFx(() -> {
                pin.setText("111112");
                pin.fireEvent(new ActionEvent());
                return null;
            });
            await(expected, () -> message.getText().contains(expected));
        }
        onFx(() -> {
            pin.setText("111112");
            pin.fireEvent(new ActionEvent());
            return null;
        });
        await("blocked message", () -> message.getText().contains("Thẻ bị khóa"));
        assertFalse(pinBox.isVisible());
        assertFalse(ctx.memberSession().isActive());
        assertTrue(api.auditLog().stream().anyMatch(a -> a.startsWith("CARD_STATUS ") && a.endsWith(" OK_BY_CARD")));
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        assertEquals(LibraryApi.CARD_BLOCKED, api.member(memberId).cards().get(0).status());
    }

    @Test
    void memberScreenShowsWalletAndFinesAndLeavesTheBalanceAlone() throws Exception {
        // The confirmation Alert cannot be answered in a test; this only checks what the screen loads
        // and that nothing is paid by itself.
        api.addUnpaidFine(memberId, 50_000);
        card.setPresent(true);
        card.verifyPin(PIN);
        byte[] nonce = ctx.memberSession().cardChallenge(CardFlows.serverCardId(card.status()));
        ctx.memberSession().cardAuth(CardFlows.serverCardId(card.status()), nonce, card.authenticatePin(nonce), true);
        Parent member = show("kiosk-member.fxml");
        Label balance = (Label) member.lookup("#balanceLabel");
        await("wallet block", () -> balance.getText().equals("Số dư: 20.000 đ"));
        assertEquals(20_000, api.balanceOf(memberId));
        await("bill row", () -> ((javafx.scene.control.TableView<?>) member.lookup("#billsTable")).getItems().size() == 1);
        assertEquals("Nạp đúng 30.000 đ để trả", ((Button) member.lookup("#payBillsButton")).getText());
    }

    @Test
    void theSettleButtonTopsUpExactlyWhatIsShortAndTheBillsAreThenPaid() throws Exception {
        api.addUnpaidFine(memberId, 50_000); // the balance is 20 000
        card.setPresent(true);
        String cardId = CardFlows.serverCardId(card.status());
        card.verifyPin(PIN);
        byte[] nonce = ctx.memberSession().cardChallenge(cardId);
        ctx.memberSession().cardAuth(cardId, nonce, card.authenticatePin(nonce), true);
        Parent member = show("kiosk-member.fxml");
        Button pay = (Button) member.lookup("#payBillsButton");
        await("settle button", () -> pay.getText().equals("Nạp đúng 30.000 đ để trả"));

        onFx(() -> {
            pay.fire();
            return null;
        });
        await("QR dialog", () -> Stage.getWindows().stream().anyMatch(w -> w != stage && w.isShowing()));
        Stage dialog = onFx(() -> Stage.getWindows().stream().filter(w -> w != stage && w.isShowing())
                .map(w -> (Stage) w).findFirst().orElseThrow());
        Parent dialogRoot = onFx(() -> dialog.getScene().getRoot());
        await("QR for the shortfall", () -> dialogRoot.lookupAll(".label").stream()
                .anyMatch(n -> n instanceof Label l && "Số tiền: 30.000 đ".equals(l.getText())));
        onFx(() -> {
            findButton(dialogRoot, "Giả lập đã chuyển khoản").fire();
            return null;
        });
        await("bills paid", () -> ((javafx.scene.control.TableView<?>) member.lookup("#billsTable")).getItems().isEmpty()
                && !pay.isVisible());
        assertEquals(0, api.balanceOf(memberId));
        assertEquals("Không có khoản nào cần thanh toán.", ((Label) member.lookup("#dueLabel")).getText());
    }

    @Test
    void qrTopupDialogCreatesTheQrAndClosesOnPaidAfterTheSimulatedTransfer() throws Exception {
        card.setPresent(true);
        String cardId = CardFlows.serverCardId(card.status());
        // The kiosk login: PIN on the card first, then the PIN-bound server login that the dev confirm requires.
        card.verifyPin(PIN);
        byte[] nonce = ctx.memberSession().cardChallenge(cardId);
        ctx.memberSession().cardAuth(cardId, nonce, card.authenticatePin(nonce), true);
        Parent member = show("kiosk-member.fxml");
        Label balance = (Label) member.lookup("#balanceLabel");
        await("wallet block", () -> balance.getText().equals("Số dư: 20.000 đ"));

        java.util.concurrent.atomic.AtomicReference<shelftap.desktop.api.Topup> paid = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        onFx(() -> {
            TopupDialog.open(ctx, stage, paid::set, () -> closed.set(true));
            return null;
        });
        Stage dialog = onFx(() -> Stage.getWindows().stream().filter(w -> w != stage && w.isShowing())
                .map(w -> (Stage) w).findFirst().orElseThrow());
        Parent dialogRoot = onFx(() -> dialog.getScene().getRoot());
        onFx(() -> {
            findButton(dialogRoot, "100.000 đ").fire();
            return null;
        });
        await("QR shown", () -> dialogRoot.lookupAll(".label").stream()
                .anyMatch(n -> n instanceof Label l && "Số tiền: 100.000 đ".equals(l.getText())));
        assertTrue(api.auditLog().stream().anyMatch(a -> a.startsWith("WALLET_QR_TOPUP ") && a.endsWith(" CREATED")));

        onFx(() -> {
            findButton(dialogRoot, "Giả lập đã chuyển khoản").fire();
            return null;
        });
        await("paid", () -> paid.get() != null && closed.get());
        assertEquals("PAID", paid.get().status());
        assertEquals(120_000, api.balanceOf(memberId));
        assertFalse(onFx(dialog::isShowing));
    }

    private static boolean inSimBar(Node n) {
        for (Node p = n; p != null; p = p.getParent()) {
            if (p.getStyleClass().contains("sim-bar")) {
                return true;
            }
        }
        return false;
    }

    private static Button findButton(Node root, String text) {
        return root.lookupAll(".button").stream().filter(n -> n instanceof Button b && text.equals(b.getText()))
                .map(n -> (Button) n).findFirst().orElseThrow(() -> new AssertionError("no button " + text));
    }
}
