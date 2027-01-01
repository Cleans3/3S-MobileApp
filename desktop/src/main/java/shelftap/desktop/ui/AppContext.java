package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.LibraryApis;
import shelftap.desktop.api.MemberSession;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.tag.TagReader;
import shelftap.desktop.tag.TagReaders;
import shelftap.desktop.ui.flow.CardFlows;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * State shared by every screen: the one {@link CardService}, {@link LibraryApi}, {@link MemberSession} and
 * {@link TagReader} of the process, the flows built on them, and a single background thread that runs every card,
 * tag and server call in order, off the JavaFX thread.
 * After each background job the card status (C8) is read again and published in {@link #cardStatus()}.
 */
public final class AppContext {
    private final CardService card;
    private final LibraryApi api;
    private final MemberSession memberSession;
    private final TagReader tagReader;
    private final CardFlows flows;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shelftap-worker");
        t.setDaemon(true);
        return t;
    });

    private final ObjectProperty<CardStatus> cardStatus = new SimpleObjectProperty<>();
    private final StringProperty cardStatusError = new SimpleStringProperty();
    private final IntegerProperty cardGeneration = new SimpleIntegerProperty();
    private final IntegerProperty serverDataVersion = new SimpleIntegerProperty();
    private final BooleanProperty busy = new SimpleBooleanProperty();
    private final ObjectProperty<MemberSummary> selectedMember = new SimpleObjectProperty<>();
    private int running;
    private boolean polling;
    private boolean kioskNeedsRemoval;

    private Navigator navigator;
    private java.util.function.Consumer<DeskPane> deskNavigator = p -> { };

    /** The sections of the librarian window, for jumping between them from inside a section. */
    public enum DeskPane { MEMBERS, CIRCULATION, ISSUE, CARD_LOCK, PROFILE }

    /** Shows a section of the librarian window (no-op outside it). Used on the FX thread. */
    public void showDeskPane(DeskPane pane) {
        deskNavigator.accept(pane);
    }

    public void setDeskNavigator(java.util.function.Consumer<DeskPane> deskNavigator) {
        this.deskNavigator = deskNavigator == null ? p -> { } : deskNavigator;
    }

    /** Screen switching, implemented by {@link shelftap.desktop.App}. */
    public interface Navigator {
        /** Librarian login. */
        void showLogin();

        /** Librarian main window. */
        void showMain();

        /** The waiting screen of the kiosk ("Mời đặt thẻ thư viện vào đầu đọc"). */
        void showKioskHome();

        /** The member screen of a kiosk session (shown after the PIN was verified). */
        void showKioskMember();
    }

    public AppContext(CardService card, LibraryApi api) {
        this(card, api, LibraryApis.createMemberSession(api), TagReaders.create());
    }

    public AppContext(CardService card, LibraryApi api, MemberSession memberSession, TagReader tagReader) {
        this.card = card;
        this.api = api;
        this.memberSession = memberSession;
        this.tagReader = tagReader;
        if (tagReader instanceof shelftap.desktop.tag.SimulatedTagReader sim) {
            sim.setSource(() -> api.shelfBooks().stream().map(b -> new shelftap.desktop.tag.SimulatedTagReader.SampleTag(
                    b.tagId(), b.barcode(), b.title(), b.status())).toList());
        }
        this.flows = new CardFlows(card, api);
    }

    public CardService card() {
        return card;
    }

    public LibraryApi api() {
        return api;
    }

    public MemberSession memberSession() {
        return memberSession;
    }

    public TagReader tagReader() {
        return tagReader;
    }

    public CardFlows flows() {
        return flows;
    }

    /**
     * True after a kiosk session ended while the card was still in the reader: the waiting screen then ignores the
     * card until it was taken out once, so the same card does not start a new session by itself. Used on the FX thread.
     */
    public boolean kioskNeedsRemoval() {
        return kioskNeedsRemoval;
    }

    public void setKioskNeedsRemoval(boolean kioskNeedsRemoval) {
        this.kioskNeedsRemoval = kioskNeedsRemoval;
    }

    /** After a librarian logs out the window goes to the kiosk, so the next member can use it (SPEC.md §4). */
    public void showAfterLogout() {
        navigator.showKioskHome();
    }

    public Navigator navigator() {
        return navigator;
    }

    public void setNavigator(Navigator navigator) {
        this.navigator = navigator;
    }

    /** Last C8 status read, null if the last read failed (see {@link #cardStatusError()}). */
    public ObjectProperty<CardStatus> cardStatus() {
        return cardStatus;
    }

    public StringProperty cardStatusError() {
        return cardStatusError;
    }

    /** Bumped whenever the card is pulled/reinserted or replaced, so screens drop what they showed of the old session. */
    public IntegerProperty cardGeneration() {
        return cardGeneration;
    }

    /** Bumped after a screen changed member/card/loan/fine rows on the server, so screens reload. */
    public IntegerProperty serverDataVersion() {
        return serverDataVersion;
    }

    public void serverDataChanged() {
        serverDataVersion.set(serverDataVersion.get() + 1);
    }

    /** True while a background job runs; action buttons bind their disable state to it. */
    public BooleanProperty busy() {
        return busy;
    }

    /** The member picked in the "Thành viên" screen, offered to the other librarian screens. */
    public ObjectProperty<MemberSummary> selectedMember() {
        return selectedMember;
    }

    /**
     * Runs {@code work} on the worker thread; then, on the FX thread, {@code onSuccess} or {@code onError}. The card
     * status is refreshed afterwards either way.
     */
    public <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onError) {
        markBusy(+1);
        worker.execute(() -> {
            T result = null;
            Throwable failure = null;
            try {
                result = work.call();
            } catch (Throwable t) {
                failure = t;
            }
            CardStatus status = null;
            String statusError = null;
            try {
                status = card.status();
            } catch (RuntimeException e) {
                statusError = Ui.message(e);
            }
            T r = result;
            Throwable f = failure;
            CardStatus s = status;
            String se = statusError;
            Platform.runLater(() -> {
                cardStatus.set(s);
                cardStatusError.set(se);
                markBusy(-1);
                if (f == null) {
                    if (onSuccess != null) {
                        onSuccess.accept(r);
                    }
                } else if (onError != null) {
                    onError.accept(f);
                } else {
                    Ui.showError(f);
                }
            });
        });
    }

    /**
     * A background check that must not flood the single worker: runs {@code work} on the worker thread unless a job or
     * another poll is already running, in which case this call is skipped (returns false). It marks nothing busy and
     * does not re-read the card status. {@code onResult} runs on the FX thread; a failed {@code work} gives
     * {@code onResult(null)}. Call from the FX thread only.
     */
    public <T> boolean poll(Callable<T> work, Consumer<T> onResult) {
        if (polling || running > 0) {
            return false;
        }
        polling = true;
        worker.execute(() -> {
            T result = null;
            try {
                result = work.call();
            } catch (Throwable ignored) {
                // a failed check counts as "no answer"
            }
            T r = result;
            Platform.runLater(() -> {
                polling = false;
                onResult.accept(r);
            });
        });
        return true;
    }

    /** {@link #run} for work with no result. */
    public void runVoid(ThrowingRunnable work, Runnable onSuccess, Consumer<Throwable> onError) {
        run(() -> {
            work.run();
            return null;
        }, ignored -> {
            if (onSuccess != null) {
                onSuccess.run();
            }
        }, onError);
    }

    /** Reads the card status again (C8) and publishes it. */
    public void refreshCardStatus() {
        run(() -> null, null, null);
    }

    /** "Rút thẻ / cắm lại": ends any kiosk member session and re-selects the applet (clearing PIN/admin session). */
    public void reinsertCard(Runnable after) {
        runVoid(() -> {
            try {
                memberSession.logout();
            } catch (RuntimeException ignored) {
                // always proceed with card reinsert
            }
            card.reinsert();
        }, () -> {
            cardGeneration.set(cardGeneration.get() + 1);
            if (after != null) {
                after.run();
            }
        }, Ui::showError);
    }

    private void markBusy(int delta) {
        running += delta;
        busy.set(running > 0);
    }

    public void shutdown() {
        worker.shutdownNow();
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
