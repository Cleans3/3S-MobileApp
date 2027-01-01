package shelftap.desktop.ui;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.util.StringConverter;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberUpdate;
import shelftap.desktop.ui.flow.CardFlows;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Desk dialog that edits a member's record ({@code PUT /api/members/{id}}). Password, wallet and fee date are not here. */
final class MemberEditDialog {
    private MemberEditDialog() {
    }

    static Optional<MemberUpdate> show(MemberDetail d) {
        TextField name = new TextField(d.fullName());
        TextField email = new TextField(d.email());
        DatePicker dob = new DatePicker(d.dateOfBirth());
        dob.setConverter(new StringConverter<>() {
            @Override
            public String toString(LocalDate v) {
                return Ui.date(v);
            }

            @Override
            public LocalDate fromString(String s) {
                try {
                    return s == null || s.isBlank() ? null : LocalDate.parse(s.strip(), Ui.DATE);
                } catch (RuntimeException e) {
                    return null;
                }
            }
        });
        TextField cccd = new TextField(d.cccd());
        Ui.digitsOnly(cccd, 12);
        TextField phone = new TextField(d.phone());
        ComboBox<String> type = combo(LibraryApi.MEMBER_TYPES, CardFlows::memberTypeLabel, d.memberType());
        ComboBox<String> status = combo(List.of(MemberUpdate.ACTIVE, MemberUpdate.SUSPENDED),
                s -> MemberUpdate.ACTIVE.equals(s) ? "Hoạt động" : "Tạm ngưng", d.status());
        Label error = new Label();
        error.setWrapText(true);
        error.getStyleClass().add("msg-error");

        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.setPadding(new Insets(12));
        String[] labels = {"Họ tên", "Email", "Ngày sinh", "CCCD", "Điện thoại", "Loại thành viên", "Trạng thái"};
        javafx.scene.Node[] fields = {name, email, dob, cccd, phone, type, status};
        for (int i = 0; i < labels.length; i++) {
            grid.add(new Label(labels[i]), 0, i);
            grid.add(fields[i], 1, i);
        }
        grid.add(error, 0, labels.length, 2, 1);

        Dialog<MemberUpdate> dialog = new Dialog<>();
        dialog.setTitle("Sửa thông tin thành viên");
        dialog.setHeaderText(d.fullName());
        ButtonType save = new ButtonType("Lưu", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(grid);

        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            List<String> problems = problems(read(name, email, dob, cccd, phone, type, status));
            if (!problems.isEmpty()) {
                error.setText(String.join("\n", problems));
                ev.consume();
            }
        });
        dialog.setResultConverter(bt -> bt == save ? read(name, email, dob, cccd, phone, type, status) : null);
        return dialog.showAndWait();
    }

    private static MemberUpdate read(TextField name, TextField email, DatePicker dob, TextField cccd, TextField phone,
                                     ComboBox<String> type, ComboBox<String> status) {
        LocalDate date = dob.getConverter().fromString(dob.getEditor().getText());
        return new MemberUpdate(strip(name.getText()), strip(email.getText()), date, strip(cccd.getText()),
                strip(phone.getText()), type.getValue(), status.getValue());
    }

    private static List<String> problems(MemberUpdate u) {
        List<String> p = new ArrayList<>();
        if (u.fullName() == null || u.fullName().isEmpty() || u.fullName().length() > 100) {
            p.add("Họ tên không được trống (tối đa 100 ký tự).");
        }
        if (u.email() == null || !u.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            p.add("Email không hợp lệ.");
        }
        if (u.dateOfBirth() == null || !u.dateOfBirth().isBefore(LocalDate.now())) {
            p.add("Ngày sinh phải là ngày trong quá khứ (dd/MM/yyyy).");
        }
        if (u.cccd() == null || !u.cccd().matches("\\d{12}")) {
            p.add("CCCD phải gồm đúng 12 chữ số.");
        }
        if (u.phone() == null || !u.phone().matches("\\+?\\d{8,15}")) {
            p.add("Số điện thoại phải gồm 8 đến 15 chữ số.");
        }
        if (u.memberType() == null) {
            p.add("Chọn loại thành viên.");
        }
        if (u.status() == null) {
            p.add("Chọn trạng thái.");
        }
        return p;
    }

    private static ComboBox<String> combo(List<String> items, Function<String, String> label, String value) {
        ComboBox<String> c = new ComboBox<>(FXCollections.observableArrayList(items));
        c.setConverter(new StringConverter<>() {
            @Override
            public String toString(String s) {
                return s == null ? "" : label.apply(s);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        c.setValue(value);
        return c;
    }

    private static String strip(String s) {
        return s == null ? null : s.strip();
    }
}
