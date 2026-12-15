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
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.FakeCardService;
import shelftap.desktop.card.JcardsimCardService;
import shelftap.desktop.tag.SimulatedTagReader;
import shelftap.desktop.ui.flow.CardFlows;

import java.awt.GraphicsEnvironment;
import java.lang.reflect.Proxy;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * F-02 / F-26: with the simulated card (the default, no reader) a librarian issues a card at the desk and hands the very
 * same card to the kiosk in the same process, because jCardSim has no card to give a freshly started kiosk process.
 * The kiosk still reads the card, asks for the PIN on the keypad and starts the CARD_PIN session; nothing is skipped.
 * With a real reader the switch does not exist. Skipped where there is no display.
 */
class SimStationSwitchTest {
    private static final String PIN = "482913";

    private FakeLibraryApi api;
    private CardService card;
    private AppContext ctx;
    private Stage stage;
    private String memberId;
    private final AtomicInteger homeCalls = new AtomicInteger();
    private final AtomicInteger loginCalls = new AtomicInteger();
    private final AtomicInteger memberCalls = new AtomicInteger();

    @BeforeAll
    static void startFx() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "no display");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyRunning) {
            started.complete(null);
        }
        started.get(20, TimeUnit.SECONDS);
        Platform.setImplicitExit(false);
    }

    @BeforeEach
    void setUp() throws Exception {
        api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        memberId = api.searchMembers("Nguyễn Văn An").get(0).memberId();
        onFx(() -> {
            stage = new Stage();
            return null;
        });
    }

    private void start(CardService c) {
        card = c;
        ctx = new AppContext(card, api, new FakeMemberSession(api), new SimulatedTagReader());
        ctx.setNavigator(new AppContext.Navigator() {
            @Override
            public void showLogin() {
                ctx.kioskScreen().set(false);
                loginCalls.incrementAndGet();
            }

            @Override
            public void showMain() {
                ctx.kioskScreen().set(false);
            }

            @Override
            public void showKioskHome() {
                ctx.kioskScreen().set(true);
                homeCalls.incrementAndGet();
            }

            @Override
            public void showKioskMember() {
                ctx.kioskScreen().set(true);
                memberCalls.incrementAndGet();
            }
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
    void theCardIssuedAtTheDeskIsTheCardTheKioskReadsAndItStillAsksForThePin() throws Exception {
        JcardsimCardService sim = new JcardsimCardService(); // the real applet, as in the default demo run
        start(sim);
        sim.setPresent(true);
        new CardFlows(sim, api).issue(memberId, PIN, PIN, null); // desk: "Phát hành thẻ"
        assertTrue(api.currentStaff().isPresent(), "the librarian is signed in at the desk");

        onFx(() -> {
            ctx.switchStation(); // desk screen: "Sang kiosk"
            return null;
        });
        await("kiosk home", () -> homeCalls.get() == 1);
        assertTrue(api.currentStaff().isEmpty(), "no librarian token is left at the kiosk");
        assertFalse(ctx.memberSession().isActive());
        assertTrue(sim.isPresent(), "the card stays in the reader");

        Parent home = show("kiosk-home.fxml");
        Node pinBox = home.lookup("#pinBox");
        Label message = (Label) home.lookup("#message");
        await("PIN keypad", pinBox::isVisible);
        assertFalse(ctx.memberSession().isActive(), "no session before the PIN");

        PasswordField pin = (PasswordField) home.lookup("#pinField");
        onFx(() -> {
            pin.setText("111112");
            pin.fireEvent(new ActionEvent());
            return null;
        });
        await("wrong PIN message", () -> message.getText().contains("còn 2 lần"));
        assertEquals(0, memberCalls.get(), "a wrong PIN does not open the member screen");

        onFx(() -> {
            pin.setText(PIN);
            pin.fireEvent(new ActionEvent());
            return null;
        });
        await("member screen", () -> memberCalls.get() == 1);
        assertTrue(((FakeMemberSession) ctx.memberSession()).pinBound(), "CARD_PIN login, not the plain card login");
    }

    @Test
    void theKioskCanGoBackToTheDeskAndEndsItsSession() throws Exception {
        FakeCardService fake = new FakeCardService();
        start(fake);
        fake.setPresent(true);
        new CardFlows(fake, api).issue(memberId, PIN, PIN, null);
        fake.verifyPin(PIN);
        ctx.kioskScreen().set(true); // a kiosk screen is showing

        onFx(() -> {
            ctx.switchStation(); // kiosk screen: "Về máy thủ thư"
            return null;
        });
        await("librarian login", () -> loginCalls.get() == 1);
        assertFalse(card.status().pinOk(), "the PIN session on the card ended");
        assertFalse(ctx.memberSession().isActive());
    }

    @Test
    void theButtonNamesTheOtherStationAndMovesWithTheScreen() throws Exception {
        start(new FakeCardService());
        Parent bar = show("simbar.fxml");
        Button station = (Button) bar.lookup("#stationButton");
        assertTrue(bar.isVisible());
        assertEquals("Sang kiosk", onFx(station::getText));
        onFx(() -> {
            ctx.kioskScreen().set(true);
            return null;
        });
        assertEquals("Về máy thủ thư", onFx(station::getText));
    }

    @Test
    void aRealReaderHasNoSwitchAtAll() throws Exception {
        FakeCardService fake = new FakeCardService();
        // Same card, but not a SimulatedCard: what the PC/SC service looks like to the screens.
        CardService reader = (CardService) Proxy.newProxyInstance(CardService.class.getClassLoader(),
                new Class<?>[] {CardService.class}, (proxy, method, args) -> {
                    try {
                        return method.invoke(fake, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        start(reader);
        assertFalse(ctx.simulated());
        assertThrows(IllegalStateException.class, () -> ctx.switchStation());
        Parent home = show("kiosk-home.fxml");
        Parent bar = (Parent) home.lookup(".sim-bar");
        assertFalse(bar.isVisible());
        assertFalse(bar.isManaged());
        assertEquals(0, homeCalls.get() + loginCalls.get(), "nothing navigated");
        assertTrue(api.currentStaff().isPresent(), "the refused switch left the session alone");
    }
}
