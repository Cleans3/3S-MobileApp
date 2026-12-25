package shelftap.desktop.ui;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import shelftap.desktop.api.CopyInput;
import shelftap.desktop.api.CopyItem;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberEdit;
import shelftap.desktop.api.StaffItem;
import shelftap.desktop.api.Ticket;
import shelftap.desktop.api.TitleInput;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.CatalogForm;
import shelftap.desktop.ui.flow.MemberForm;
import shelftap.desktop.ui.flow.StaffForm;
import shelftap.desktop.ui.flow.StaffLogin;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/** The modal forms of the librarian screens. Each returns the validated input, or empty when cancelled. */
final class Dialogs {
    /** A new staff account as entered by an admin (the password is generated or typed). */
    record NewStaff(String username, String email, String password, String role) {
        @Override
        public String toString() {
            return "NewStaff[username=" + username + ", email=" + email + ", role=" + role + ", password=***]";
        }
    }

    /** Role and active flag of an existing staff account. */
    record StaffChange(String role, boolean active) {
    }

    private Dialogs() {
    }

    static Optional<TitleInput> title(TitleInput initial) {
        FormDialog<TitleInput> d = new FormDialog<>(initial == null ? "Thêm đầu sách" : "Sửa đầu sách");
        TextField isbn = d.row("ISBN", new TextField(initial == null ? "" : initial.isbn()));
        TextField title = d.row("Tên sách", new TextField(initial == null ? "" : initial.title()));
        TextField authors = d.row("Tác giả (cách nhau bằng ;)",
                new TextField(initial == null ? "" : String.join("; ", initial.authors())));
        TextField subjects = d.row("Chủ đề (cách nhau bằng ;)",
                new TextField(initial == null ? "" : String.join("; ", initial.subjects())));
        TextField cover = d.row("Ảnh bìa (URL, tùy chọn)",
                new TextField(initial == null || initial.coverUrl() == null ? "" : initial.coverUrl()));
        return d.show(() -> new TitleInput(isbn.getText().strip(), title.getText().strip(),
                        CatalogForm.split(authors.getText()), CatalogForm.split(subjects.getText()),
                        cover.getText().isBlank() ? null : cover.getText().strip()),
                CatalogForm::titleProblems);
    }

    /** Create ({@code existing == null}, no status field) or edit a copy; the tag can be scanned with the tag reader. */
    static Optional<CopyInput> copy(AppContext ctx, CopyItem existing) {
        boolean editing = existing != null;
        FormDialog<CopyInput> d = new FormDialog<>(editing ? "Sửa bản sao" : "Thêm bản sao");
        TextField barcode = d.row("Mã vạch", new TextField(editing ? existing.barcode() : ""));
        TextField tag = new TextField(editing && existing.tagId() != null ? existing.tagId() : "");
        tag.setPromptText("16 ký tự hex, để trống nếu chưa gắn tag");
        HBox.setHgrow(tag, Priority.ALWAYS);
        Button scan = new Button("Đọc tag");
        scan.setOnAction(e -> ctx.run(() -> ctx.tagReader().readTagId(), id -> {
            if (id != null) {
                tag.setText(id);
            }
        }, Ui::showError));
        d.row("Tag NFC", new HBox(6, tag, scan));
        TextField shelf = d.row("Kệ", new TextField(editing && existing.shelf() != null ? existing.shelf() : ""));
        ComboBox<String> status = new ComboBox<>(FXCollections.observableArrayList(LibraryApi.COPY_STATUSES));
        status.setConverter(labelConverter(CatalogForm::copyStatusLabel));
        if (editing) {
            status.setValue(existing.status());
            d.row("Trạng thái", status);
        }
        return d.show(() -> new CopyInput(barcode.getText().strip(), CatalogForm.tagOrNull(tag.getText()),
                        shelf.getText().isBlank() ? null : shelf.getText().strip(), editing ? status.getValue() : null),
                c -> CatalogForm.copyProblems(c, editing));
    }

    static Optional<MemberEdit> member(MemberDetail m) {
        FormDialog<MemberEdit> d = new FormDialog<>("Sửa hồ sơ thành viên");
        TextField name = d.row("Họ tên", new TextField(m.fullName()));
        TextField email = d.row("Email", new TextField(m.email()));
        DatePicker dob = d.row("Ngày sinh", new DatePicker());
        dob.setConverter(Ui.dateConverter());
        dob.setValue(m.dateOfBirth());
        dob.setPromptText("dd/MM/yyyy");
        TextField cccd = d.row("CCCD (12 số)", new TextField(m.cccd()));
        Ui.digitsOnly(cccd, 12);
        TextField phone = d.row("Số điện thoại", new TextField(m.phone()));
        CheckBox student = new CheckBox(CardFlows.memberTypeLabel("STUDENT"));
        student.setSelected(m.discounts().contains("STUDENT"));
        CheckBox staff = new CheckBox(CardFlows.memberTypeLabel("STAFF"));
        staff.setSelected(m.discounts().contains("STAFF"));
        d.row("Ưu đãi phí", new HBox(12, student, staff));
        return d.show(() -> new MemberEdit(name.getText().strip(), email.getText().strip(),
                        dob.getConverter().fromString(dob.getEditor().getText()), cccd.getText(), phone.getText().strip(),
                        discounts(student, staff)),
                e -> MemberForm.problems(e, LocalDate.now()));
    }

    /** The two discount boxes as the {@code discounts} of API.md. */
    static List<String> discounts(CheckBox student, CheckBox staff) {
        List<String> out = new ArrayList<>();
        if (student.isSelected()) {
            out.add("STUDENT");
        }
        if (staff.isSelected()) {
            out.add("STAFF");
        }
        return out;
    }

    /** The librarian's decision on a lost or damaged book, filled in from the report; empty when cancelled. */
    static Optional<LossDecision.Choice> resolve(Ticket t) {
        FormDialog<LossDecision.Choice> d = new FormDialog<>("Mất / hỏng: " + t.title());
        if (t.report() != null) {
            d.note("Báo " + ("LOST".equals(t.report().kind()) ? "mất" : "hỏng") + " bởi "
                    + ("SYSTEM".equals(t.report().source()) ? "hệ thống (quá hạn lâu)" : "bạn đọc")
                    + " ngày " + Ui.date(t.report().reportedAt()) + ".");
        }
        ToggleGroup group = new ToggleGroup();
        VBox options = new VBox(4);
        TextField amount = new TextField();
        Label effect = new Label();
        effect.setWrapText(true);
        Runnable fill = () -> {
            String outcome = group.getSelectedToggle() == null ? null : (String) group.getSelectedToggle().getUserData();
            Long suggested = LossDecision.suggested(t.charges(), outcome);
            amount.setText(suggested == null ? "" : suggested.toString());
            amount.setDisable(outcome == null || "DISMISS".equals(outcome));
            effect.setText(LossDecision.effect(outcome));
        };
        for (String outcome : LossDecision.outcomes(t.report())) {
            RadioButton b = new RadioButton(LossDecision.label(outcome));
            b.setId("outcome-" + outcome);
            b.setUserData(outcome);
            b.setToggleGroup(group);
            b.setSelected(outcome.equals(LossDecision.preselected(t.report())));
            options.getChildren().add(b);
        }
        group.selectedToggleProperty().addListener((obs, o, n) -> fill.run());
        fill.run();
        d.row("Kết quả", options);
        amount.setId("chargeField");
        d.row("Số tiền thu (đ)", amount);
        d.row("Sẽ làm gì", effect);
        d.note("Phạt quá hạn (nếu có) được ghi riêng.");
        Supplier<String> picked = () -> group.getSelectedToggle() == null ? null
                : (String) group.getSelectedToggle().getUserData();
        return d.show(() -> LossDecision.choice(picked.get(), amount.getText(), t.charges()),
                c -> LossDecision.problems(c.outcome(), amount.getText()));
    }

    static Optional<NewStaff> newStaff() {
        FormDialog<NewStaff> d = new FormDialog<>("Thêm tài khoản nhân viên");
        TextField username = d.row("Tên đăng nhập", new TextField());
        TextField email = d.row("Email (nhận mật khẩu)", new TextField());
        GeneratedPasswordBox password = d.row("Mật khẩu ban đầu (" + StaffForm.PASSWORD_MIN + " đến "
                + StaffForm.PASSWORD_MAX + " ký tự)", new GeneratedPasswordBox());
        ComboBox<String> role = d.row("Vai trò", roleBox());
        role.setValue(LibraryApi.ROLE_LIBRARIAN);
        return d.show(() -> new NewStaff(username.getText().strip(), email.getText().strip(), password.password(),
                        role.getValue()),
                s -> StaffForm.createProblems(s.username(), s.email(), s.password(), s.role()));
    }

    /**
     * After an account was created: says where the password went and keeps it on screen, selectable and copyable,
     * until the dialog is closed (it is not shown again).
     */
    static void createdAccount(String title, String who, String email, String password, boolean emailSent) {
        javafx.scene.control.Dialog<Void> d = new javafx.scene.control.Dialog<>();
        d.setTitle(title);
        d.setHeaderText(null);
        javafx.scene.control.Label result = new javafx.scene.control.Label(StaffForm.emailResult(email, emailSent));
        result.setWrapText(true);
        result.getStyleClass().add(emailSent ? "msg-ok" : "msg-error");
        TextField pw = new TextField(password);
        pw.setEditable(false);
        pw.getStyleClass().add("mono");
        Button copy = new Button("Sao chép");
        copy.setOnAction(e -> {
            javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent();
            content.putString(password);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
        });
        HBox.setHgrow(pw, Priority.ALWAYS);
        javafx.scene.control.Label hint = new javafx.scene.control.Label(
                "Mật khẩu ban đầu của " + who + " (phải đổi ở lần đăng nhập đầu, sẽ không hiện lại):");
        hint.setWrapText(true);
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8, result, hint, new HBox(6, pw, copy));
        box.setPadding(new javafx.geometry.Insets(12));
        box.setMinWidth(420);
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().add(Ui.OK);
        d.showAndWait();
    }

    static Optional<StaffChange> staffChange(StaffItem s) {
        FormDialog<StaffChange> d = new FormDialog<>("Sửa tài khoản " + s.username());
        ComboBox<String> role = d.row("Vai trò", roleBox());
        role.setValue(s.role());
        CheckBox active = d.row("Trạng thái", new CheckBox("Đang hoạt động (bỏ chọn để khóa tài khoản)"));
        active.setSelected(s.active());
        return d.show(() -> new StaffChange(role.getValue(), active.isSelected()),
                c -> c.role() == null ? List.of("Chưa chọn vai trò.") : List.of());
    }

    /** The new password for a staff account, or empty when cancelled. */
    static Optional<String> staffPassword(StaffItem s) {
        FormDialog<String> d = new FormDialog<>("Đặt lại mật khẩu của " + s.username());
        PasswordField password = d.row("Mật khẩu mới (" + StaffForm.PASSWORD_MIN + " đến " + StaffForm.PASSWORD_MAX
                + " ký tự)", new PasswordField());
        return d.show(password::getText, p -> {
            String problem = StaffForm.passwordProblem(p);
            return problem == null ? List.of() : List.of(problem);
        });
    }

    /** The librarian's password, asked again for a dangerous action; empty when cancelled. */
    static Optional<String> passwordAgain(String previousError) {
        FormDialog<String> d = new FormDialog<>("Nhập lại mật khẩu");
        d.note("Thao tác này cần xác nhận lại bằng mật khẩu của bạn.");
        PasswordField password = d.row("Mật khẩu", new PasswordField());
        d.problem(previousError);
        Platform.runLater(password::requestFocus);
        return d.show(password::getText, p -> p.isEmpty() ? List.of("Vui lòng nhập mật khẩu.") : List.of());
    }

    /**
     * The staff member's own password change. {@code forced}: the account must change it before anything else, and
     * cancelling logs out.
     */
    static Optional<StaffLogin.PasswordChange> changePassword(boolean forced, String previousError) {
        FormDialog<StaffLogin.PasswordChange> d = new FormDialog<>("Đổi mật khẩu");
        if (forced) {
            d.note("Tài khoản của bạn vừa được tạo hoặc đặt lại. Hãy chọn mật khẩu của riêng bạn trước khi tiếp tục; "
                    + "hủy hộp thoại này sẽ đăng xuất.");
        }
        PasswordField current = d.row("Mật khẩu hiện tại", new PasswordField());
        PasswordField next = d.row("Mật khẩu mới (" + StaffForm.PASSWORD_MIN + " đến " + StaffForm.PASSWORD_MAX
                + " ký tự)", new PasswordField());
        PasswordField repeat = d.row("Nhập lại mật khẩu mới", new PasswordField());
        d.problem(previousError);
        Platform.runLater(current::requestFocus);
        return d.show(() -> new StaffLogin.PasswordChange(current.getText(), next.getText()),
                c -> StaffForm.changeProblems(c.current(), c.next(), repeat.getText()));
    }

    private static ComboBox<String> roleBox() {
        ComboBox<String> box = new ComboBox<>(FXCollections.observableArrayList(LibraryApi.STAFF_ROLES));
        box.setConverter(labelConverter(StaffForm::roleLabel));
        return box;
    }

    static StringConverter<String> labelConverter(Function<String, String> label) {
        return new StringConverter<>() {
            @Override
            public String toString(String v) {
                return v == null ? "" : label.apply(v);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        };
    }
}
