package shelftap.desktop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.desktop.api.FakeLibraryApi;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberEdit;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.FakeCardService;

/** The member edit and "Mất / hỏng" dialogs on a real stage, driven the way the librarian does. */
class DeskDialogsTest {
    private FakeLibraryApi api;
    private AppContext ctx;
    private MemberSummary an;
    private Stage stage;

    @BeforeAll
    static void startFx() throws Exception {
        FxTestSupport.start();
    }

    @BeforeEach
    void setUp() {
        api = new FakeLibraryApi();
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        an = api.searchMembers("Nguyễn Văn An").get(0);
        ctx = new AppContext(new FakeCardService(), api);
    }

    @AfterEach
    void tearDown() throws Exception {
        onFx(() -> {
            if (stage != null) {
                stage.close(); // other UI tests look for "the one open window"
            }
            return null;
        });
        ctx.shutdown();
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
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

    private static void await(String what, BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (onFx(condition::getAsBoolean)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    /** The pane of the dialog that is open now, or null. */
    private static DialogPane openDialog() {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                .findFirst().orElse(null);
    }

    private static List<CheckBox> checkBoxes(DialogPane pane) {
        return pane.lookupAll(".check-box").stream().map(CheckBox.class::cast).toList();
    }

    @Test
    void theEditDialogKeepsBothDiscountsWhenSomethingElseChanges() throws Exception {
        MemberDetail d = api.member(an.memberId());
        MemberDetail both = api.updateMember(d.memberId(), new MemberEdit(d.fullName(), d.email(), d.dateOfBirth(),
                d.cccd(), d.phone(), List.of("STUDENT", "STAFF")));
        CompletableFuture<MemberEdit> result = new CompletableFuture<>();
        Platform.runLater(() -> result.complete(Dialogs.member(both).orElseThrow()));
        await("edit dialog", () -> openDialog() != null);
        onFx(() -> {
            DialogPane pane = openDialog();
            assertEquals(2, checkBoxes(pane).stream().filter(CheckBox::isSelected).count());
            TextField phone = pane.lookupAll(".text-field").stream().map(TextField.class::cast)
                    .filter(f -> both.phone().equals(f.getText())).findFirst().orElseThrow();
            phone.setText("0912777000");
            ((Button) pane.lookupButton(Ui.OK)).fire();
            return null;
        });

        MemberEdit edit = result.get(15, TimeUnit.SECONDS);
        assertEquals(List.of("STUDENT", "STAFF"), edit.discounts());
        assertEquals("0912777000", edit.phone());
    }

    @Test
    void theCirculationScreenHandsOverAReadyTicketAndResolvesADamagedReport() throws Exception {
        String title = api.searchTitles("Số đỏ", 0, 1).items().get(0).titleId();
        String code = api.addReadyReservation(an.memberId(), title);
        Loan loan = api.deskCheckout(an.memberId(), "00000000000104E0");
        api.addReport(loan.loanId(), "DAMAGED", "MEMBER");
        Parent root = onFx(() -> {
            Parent p = Ui.load("circulation.fxml", ctx);
            stage = new Stage();
            stage.setScene(new Scene(p, 1200, 900));
            stage.show();
            ctx.selectedMember().set(an);
            return p;
        });
        TableView<?> ready = (TableView<?>) lookup(root, "readyTable");
        TableView<?> loans = (TableView<?>) lookup(root, "loansTable");
        await("ready ticket", () -> ready.getItems().size() == 1 && loans.getItems().size() == 1);
        Label message = (Label) lookup(root, "loanMessage");

        onFx(() -> {
            ready.getSelectionModel().selectFirst();
            ((Button) lookup(root, "handOverButton")).fire();
            return null;
        });
        await("handed over", () -> ready.getItems().isEmpty() && loans.getItems().size() == 2
                && message.getText().contains(code) && !ctx.busy().get());

        onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<Loan> table = (TableView<Loan>) loans;
            table.getSelectionModel().select(table.getItems().stream()
                    .filter(l -> l.loanId().equals(loan.loanId())).findFirst().orElseThrow());
            ((Button) lookup(root, "lossButton")).fire();
            return null;
        });
        await("decision dialog", () -> openDialog() != null);
        onFx(() -> {
            DialogPane pane = openDialog();
            RadioButton minor = (RadioButton) pane.lookup("#outcome-DAMAGED_MINOR");
            assertTrue(minor.isSelected(), "a DAMAGED report preselects the minor damage");
            assertEquals("45000", ((TextField) pane.lookup("#chargeField")).getText());
            ((Button) pane.lookupButton(Ui.OK)).fire();
            return null;
        });
        await("resolved", () -> message.getText().contains("Hỏng nhẹ") && loans.getItems().size() == 1);
        assertEquals(45_000, api.memberFines(an.memberId()).get(0).amountVnd());
        assertEquals("DAMAGED", api.memberFines(an.memberId()).get(0).kind());
    }

    /** By fx:id, also inside a ScrollPane or SplitPane whose skin has not put its content in the scene yet. */
    private static Node lookup(Parent root, String id) {
        Node found = find(root, id);
        if (found == null) {
            throw new AssertionError("no node " + id);
        }
        return found;
    }

    private static Node find(Node n, String id) {
        if (n == null) {
            return null;
        }
        if (id.equals(n.getId())) {
            return n;
        }
        List<? extends Node> children = switch (n) {
            case javafx.scene.control.SplitPane s -> s.getItems();
            case javafx.scene.control.ScrollPane s -> s.getContent() == null ? List.of() : List.of(s.getContent());
            case Parent p -> p.getChildrenUnmodifiable();
            default -> List.of();
        };
        for (Node child : children) {
            Node found = find(child, id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
