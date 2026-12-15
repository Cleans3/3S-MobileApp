package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.scene.Parent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.card.FakeCardService;

import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TitledPane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Loads every screen's FXML with its controller (fake backends). Skipped where there is no display. */
class FxmlLoadTest {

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
    }

    @Test
    void loginAndMainWindowLoad() throws Exception {
        FakeLibraryApi api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        AppContext ctx = new AppContext(new FakeCardService(), api);
        CompletableFuture<Parent[]> loaded = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                loaded.complete(new Parent[] {Ui.load("login.fxml", ctx), Ui.load("main.fxml", ctx)});
            } catch (Throwable t) {
                loaded.completeExceptionally(t);
            }
        });
        Parent[] roots = loaded.get(30, TimeUnit.SECONDS);
        assertNotNull(roots[0]);
        assertNotNull(roots[1]);
        ctx.shutdown();
    }

    @Test
    void kioskScreensLoad() throws Exception {
        FakeLibraryApi api = new FakeLibraryApi();
        AppContext ctx = new AppContext(new FakeCardService(), api);
        CompletableFuture<Parent[]> loaded = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                loaded.complete(new Parent[] {Ui.load("kiosk-home.fxml", ctx), Ui.load("kiosk-member.fxml", ctx),
                        Ui.load("simbar.fxml", ctx), Ui.load("wallet-pane.fxml", ctx), Ui.load("kiosk-change-pin.fxml", ctx)});
            } catch (Throwable t) {
                loaded.completeExceptionally(t);
            }
        });
        for (Parent root : loaded.get(30, TimeUnit.SECONDS)) {
            assertNotNull(root);
        }
        ctx.shutdown();
    }

    @Test
    void newLibrarianTabsLoadAndTheAdminTabIsOnlyForAdmin() throws Exception {
        for (boolean admin : new boolean[] {false, true}) {
            FakeLibraryApi api = new FakeLibraryApi();
            api.login(admin ? FakeLibraryApi.ADMIN_USERNAME : FakeLibraryApi.LIBRARIAN_USERNAME,
                    admin ? FakeLibraryApi.ADMIN_PASSWORD : FakeLibraryApi.LIBRARIAN_PASSWORD);
            AppContext ctx = new AppContext(new FakeCardService(), api);
            Parent main = onFx(() -> Ui.load("main.fxml", ctx));
            TabPane tabs = (TabPane) main.lookup("#tabs");
            assertNotNull(tabs);
            for (String name : new String[] {"catalog.fxml", "fines.fxml", "reports.fxml", "admin.fxml"}) {
                assertNotNull(onFx(() -> Ui.load(name, ctx)), name);
            }
            // the role arrives asynchronously from GET /api/staff/me
            long deadline = System.currentTimeMillis() + 10_000;
            while (System.currentTimeMillis() < deadline && onFx(() -> hasTab(tabs, "Quản trị")) != admin) {
                Thread.sleep(50);
            }
            assertEquals(admin, onFx(() -> hasTab(tabs, "Quản trị")), "admin tab only for ADMIN (admin=" + admin + ")");

            // selecting each data tab loads its list from the fake server
            for (String name : new String[] {"Danh mục sách", "Tiền phạt", "Báo cáo", "Quản trị"}) {
                onFx(() -> {
                    tabs.getTabs().stream().filter(t -> name.equals(t.getText())).findFirst()
                            .ifPresent(t -> tabs.getSelectionModel().select(t));
                    return null;
                });
                String tableId = switch (name) {
                    case "Danh mục sách" -> "titlesTable";
                    case "Tiền phạt" -> "table";
                    case "Báo cáo" -> "overdueTable";
                    default -> admin ? "table" : null;
                };
                if (tableId == null) {
                    continue;
                }
                long until = System.currentTimeMillis() + 10_000;
                while (System.currentTimeMillis() < until && onFx(() -> maxRows(main, tableId)) == 0) {
                    Thread.sleep(50);
                }
                assertTrue(onFx(() -> maxRows(main, tableId)) > 0, name + " has rows once opened (admin=" + admin + ")");
            }
            ctx.shutdown();
        }
    }

    private static boolean hasTab(TabPane tabs, String text) {
        return tabs.getTabs().stream().anyMatch(t -> text.equals(t.getText()));
    }

    /** Most rows of any table with this fx:id; skins are not built off-screen, so containers are walked by hand. */
    private static int maxRows(Node root, String id) {
        List<TableView<?>> found = new ArrayList<>();
        collect(root, id, found);
        return found.stream().mapToInt(t -> t.getItems().size()).max().orElse(0);
    }

    private static void collect(Node n, String id, List<TableView<?>> out) {
        if (n == null) {
            return;
        }
        if (n instanceof TableView<?> t && id.equals(t.getId())) {
            out.add(t);
        }
        if (n instanceof TabPane tp) {
            tp.getTabs().forEach(t -> collect(t.getContent(), id, out));
        } else if (n instanceof SplitPane sp) {
            sp.getItems().forEach(c -> collect(c, id, out));
        } else if (n instanceof ScrollPane s) {
            collect(s.getContent(), id, out);
        } else if (n instanceof TitledPane tp) {
            collect(tp.getContent(), id, out);
        }
        if (n instanceof Parent p) {
            p.getChildrenUnmodifiable().forEach(c -> collect(c, id, out));
        }
    }

    private static <T> T onFx(java.util.concurrent.Callable<T> job) throws Exception {
        CompletableFuture<T> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                done.complete(job.call());
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        return done.get(30, TimeUnit.SECONDS);
    }
}
