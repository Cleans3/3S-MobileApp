package shelftap.desktop.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.util.StringConverter;
import shelftap.desktop.api.Loan;
import shelftap.desktop.api.Ticket;

import java.util.List;
import java.util.function.Function;

/**
 * The loan tickets of the library (SPEC.md §6.3), for librarians and admins: what waits to be handed over, what is
 * out, what is overdue and what is closed. Handing over and taking back are done by scanning the book.
 */
public class TicketsController {
    private final AppContext ctx;

    @FXML private Node root;
    @FXML private ComboBox<String> stateBox;
    @FXML private Button refreshButton;
    @FXML private Button cancelButton;
    @FXML private Button returnButton;
    @FXML private Button handOverButton;
    @FXML private Label message;
    @FXML private TableView<Ticket> table;
    @FXML private TableColumn<Ticket, String> titleCol;
    @FXML private TableColumn<Ticket, String> barcodeCol;
    @FXML private TableColumn<Ticket, String> memberCol;
    @FXML private TableColumn<Ticket, String> depositCol;
    @FXML private TableColumn<Ticket, String> requestedCol;
    @FXML private TableColumn<Ticket, String> dueCol;
    @FXML private TableColumn<Ticket, String> statusCol;

    public TicketsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        stateBox.getItems().setAll(Loan.PENDING, Loan.BORROWED, Ticket.OVERDUE, Ticket.CLOSED);
        stateBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(String state) {
                return state == null ? "" : switch (state) {
                    case Loan.PENDING -> "Chờ giao sách";
                    case Loan.BORROWED -> "Đang mượn";
                    case Ticket.OVERDUE -> "Quá hạn";
                    default -> "Đã đóng";
                };
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        stateBox.getSelectionModel().selectFirst();
        stateBox.valueProperty().addListener((obs, old, v) -> load());

        col(titleCol, Ticket::title);
        col(barcodeCol, Ticket::barcode);
        col(memberCol, t -> t.memberName() == null ? "(đã đóng)" : t.memberName());
        col(depositCol, t -> Ui.vnd(t.depositVnd()));
        col(requestedCol, t -> Ui.dateTime(t.outAt() == null ? t.requestedAt() : t.outAt()));
        col(dueCol, t -> Loan.PENDING.equals(t.status()) ? "Giữ đến " + Ui.time(t.expiresAt()) : Ui.date(t.dueAt()));
        col(statusCol, TicketsController::statusLabel);
        table.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(Ticket t, boolean empty) {
                super.updateItem(t, empty);
                getStyleClass().remove("overdue-row");
                if (!empty && t != null && t.overdueDays() > 0) {
                    getStyleClass().add("overdue-row");
                }
            }
        });

        for (Button b : List.of(refreshButton, returnButton, handOverButton)) {
            b.disableProperty().bind(ctx.busy());
        }
        cancelButton.disableProperty().bind(ctx.busy().or(javafx.beans.binding.Bindings.createBooleanBinding(() -> {
            Ticket t = table.getSelectionModel().getSelectedItem();
            return t == null || !Loan.PENDING.equals(t.status());
        }, table.getSelectionModel().selectedItemProperty())));
        ctx.serverDataVersion().addListener((obs, o, n) -> {
            if (Ui.isActive(root)) {
                load();
            }
        });
        // A kiosk may add tickets at any time: reload whenever this section is shown.
        root.visibleProperty().addListener((obs, old, visible) -> {
            if (visible) {
                load();
            }
        });
    }

    private static String statusLabel(Ticket t) {
        return switch (t.status()) {
            case Loan.PENDING -> "Chờ giao";
            case Loan.BORROWED -> t.overdueDays() > 0 ? "Quá hạn " + t.overdueDays() + " ngày" : "Đang mượn";
            case Loan.RETURNED -> "Đã trả";
            case Loan.LOST -> "Mất sách";
            default -> "Đã hủy";
        };
    }

    private static void col(TableColumn<Ticket, String> c, Function<Ticket, String> f) {
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue() == null ? "" : f.apply(cd.getValue())));
    }

    private void load() {
        if (ctx.api().currentStaff().isEmpty()) {
            return;
        }
        String state = stateBox.getValue();
        ctx.run(() -> ctx.api().tickets(state), list -> table.getItems().setAll(list),
                e -> Ui.status(message, Ui.message(e), false));
    }

    @FXML
    private void onRefresh() {
        load();
    }

    @FXML
    private void onHandOver() {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            return tagId == null ? null : ctx.api().confirmTicket(tagId);
        }, loan -> {
            if (loan != null) {
                Ui.status(message, "Đã giao: " + loan.title() + " (" + loan.barcode() + "), hạn trả "
                        + Ui.date(loan.dueAt()) + ".", true);
                ctx.serverDataChanged();
            }
        }, this::failed);
    }

    @FXML
    private void onReturn() {
        ReturnDialog.scanAndReturn(ctx, root.getScene().getWindow(), res -> {
            Ui.status(message, "Đã nhận trả: " + res.loan().title() + (res.fine() == null ? "."
                    : ". Tiền phạt " + Ui.vnd(res.fine().amountVnd()) + (res.fine().isUnpaid() ? " (còn nợ)." : " (đã trừ từ ví).")),
                    res.fine() == null || !res.fine().isUnpaid());
            ctx.serverDataChanged();
        }, this::failed);
    }

    @FXML
    private void onCancel() {
        Ticket t = table.getSelectionModel().getSelectedItem();
        if (t == null || !Ui.confirm("Hủy phiếu chờ của " + t.memberName() + " (" + t.title() + ") và hoàn cọc?")) {
            return;
        }
        ctx.runVoid(() -> ctx.api().cancelTicket(t.loanId()), () -> {
            Ui.status(message, "Đã hủy phiếu và hoàn " + Ui.vnd(t.depositVnd()) + ".", true);
            ctx.serverDataChanged();
        }, this::failed);
    }

    private void failed(Throwable e) {
        Ui.status(message, Ui.message(e), false);
        load();
    }
}
