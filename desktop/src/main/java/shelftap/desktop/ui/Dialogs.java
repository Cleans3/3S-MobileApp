package shelftap.desktop.ui;

import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.util.StringConverter;
import shelftap.desktop.api.CopyInput;
import shelftap.desktop.api.CopyItem;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberEdit;
import shelftap.desktop.api.StaffItem;
import shelftap.desktop.api.TitleInput;
import shelftap.desktop.ui.flow.CardFlows;
import shelftap.desktop.ui.flow.CatalogForm;
import shelftap.desktop.ui.flow.MemberForm;
import shelftap.desktop.ui.flow.StaffForm;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** The modal forms of the librarian screens. Each returns the validated input, or empty when cancelled. */
final class Dialogs {
    /** A new password typed by an admin; never shown again. */
    record NewStaff(String username, String password, String role) {
        @Override
        public String toString() {
            return "NewStaff[username=" + username + ", role=" + role + ", password=***]";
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
        ComboBox<String> type = d.row("Loại thành viên",
                new ComboBox<>(FXCollections.observableArrayList(LibraryApi.MEMBER_TYPES)));
        type.setConverter(labelConverter(CardFlows::memberTypeLabel));
        type.setValue(m.memberType());
        return d.show(() -> new MemberEdit(name.getText().strip(), email.getText().strip(),
                        dob.getConverter().fromString(dob.getEditor().getText()), cccd.getText(), phone.getText().strip(),
                        type.getValue()),
                e -> MemberForm.problems(e, LocalDate.now()));
    }

    static Optional<NewStaff> newStaff() {
        FormDialog<NewStaff> d = new FormDialog<>("Thêm tài khoản nhân viên");
        TextField username = d.row("Tên đăng nhập", new TextField());
        PasswordField password = d.row("Mật khẩu (" + StaffForm.PASSWORD_MIN + " đến " + StaffForm.PASSWORD_MAX
                + " ký tự)", new PasswordField());
        ComboBox<String> role = d.row("Vai trò", roleBox());
        role.setValue(LibraryApi.ROLE_LIBRARIAN);
        return d.show(() -> new NewStaff(username.getText().strip(), password.getText(), role.getValue()),
                s -> StaffForm.createProblems(s.username(), s.password(), s.role()));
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
