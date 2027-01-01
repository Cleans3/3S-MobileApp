package shelftap.desktop.ui;

import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import shelftap.desktop.api.ReturnPreview;
import shelftap.desktop.api.ReturnResult;

import java.util.function.Consumer;

/**
 * Taking a book back (SPEC.md §6.3): scan, show who and what it will cost, let the librarian add a damage amount,
 * and only then record the return.
 */
final class ReturnDialog {
    private static final long MAX_DAMAGE_VND = 2_000_000;

    private ReturnDialog() {
    }

    static void scanAndReturn(AppContext ctx, Window owner, Consumer<ReturnResult> done, Consumer<Throwable> failed) {
        ctx.run(() -> {
            String tagId = ctx.tagReader().readTagId();
            return tagId == null ? null : ctx.api().returnPreview(tagId);
        }, preview -> {
            if (preview == null) {
                return;
            }
            Long damage = ask(owner, preview);
            if (damage != null) {
                ctx.run(() -> ctx.api().deskReturn(preview.ticket().tagId(), damage), done, failed);
            }
        }, failed);
    }

    /** The damage amount to charge, or null when the librarian cancels. */
    private static Long ask(Window owner, ReturnPreview p) {
        TextField damage = new TextField();
        damage.setPromptText("0");
        Ui.digitsOnly(damage, 7);
        VBox box = new VBox(8,
                new Label("Sách: " + p.ticket().title() + " (" + p.ticket().barcode() + ")"),
                new Label("Người mượn: " + p.ticket().memberName()),
                new Label("Tiền cọc sẽ hoàn: " + Ui.vnd(p.ticket().depositVnd())),
                new Label("Phạt quá hạn (" + p.ticket().overdueDays() + " ngày): " + Ui.vnd(p.fineVnd())),
                new Label("Tiền trừ do hỏng sách (đồng, để trống nếu không):"), damage);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Nhận trả sách");
        dialog.setHeaderText(null);
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.getDialogPane().setContent(box);
        ButtonType ok = new ButtonType("Xác nhận trả", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        if (dialog.showAndWait().filter(ok::equals).isEmpty()) {
            return null;
        }
        long value = damage.getText().isBlank() ? 0 : Long.parseLong(damage.getText().strip());
        return Math.min(value, MAX_DAMAGE_VND);
    }
}
