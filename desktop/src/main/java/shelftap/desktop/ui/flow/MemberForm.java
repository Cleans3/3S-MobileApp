package shelftap.desktop.ui.flow;

import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberEdit;
import shelftap.desktop.api.NewMember;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Client-side checks of the registration form, mirroring the server's rules for {@code POST /api/members}. */
public final class MemberForm {
    private static final Pattern CCCD = Pattern.compile("\\d{12}");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d{8,15}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private MemberForm() {
    }

    /** Vietnamese problems with the form, empty if it can be sent. {@code today} is for the date-of-birth check. */
    public static List<String> problems(NewMember m, LocalDate today) {
        List<String> out = new ArrayList<>(problems(new MemberEdit(m.fullName(), m.email(), m.dateOfBirth(), m.cccd(),
                m.phone(), m.memberType()), today));
        String pw = m.initialPassword();
        if (pw == null || pw.length() < StaffForm.PASSWORD_MIN || pw.length() > StaffForm.PASSWORD_MAX) {
            // The server also runs the password policy (400 PASSWORD_TOO_WEAK for a common one): its message is shown as is.
            out.add("Mật khẩu ban đầu phải dài từ " + StaffForm.PASSWORD_MIN + " đến " + StaffForm.PASSWORD_MAX
                    + " ký tự và không quá phổ biến.");
        }
        return out;
    }

    /** The profile fields shared by registration and {@code PUT /api/members/{id}}. */
    public static List<String> problems(MemberEdit m, LocalDate today) {
        List<String> out = new ArrayList<>();
        String name = m.fullName() == null ? "" : m.fullName().strip();
        if (name.isEmpty()) {
            out.add("Chưa nhập họ tên.");
        } else if (name.length() > 100) {
            out.add("Họ tên tối đa 100 ký tự.");
        } else if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 64) {
            out.add("Họ tên quá dài để ghi lên thẻ (tối đa 64 byte UTF-8).");
        }
        if (m.email() == null || !EMAIL.matcher(m.email().strip()).matches()) {
            out.add("Email không hợp lệ.");
        }
        if (m.dateOfBirth() == null) {
            out.add("Chưa chọn ngày sinh.");
        } else if (!m.dateOfBirth().isBefore(today)) {
            out.add("Ngày sinh phải ở trong quá khứ.");
        }
        if (m.cccd() == null || !CCCD.matcher(m.cccd()).matches()) {
            out.add("CCCD phải gồm đúng 12 chữ số.");
        }
        if (m.phone() == null || !PHONE.matcher(m.phone()).matches()) {
            out.add("Số điện thoại phải gồm 8 đến 15 chữ số (có thể bắt đầu bằng +).");
        } else if (m.phone().length() > 15) {
            // The server takes "+" and 15 digits, but the card's phone field (card-spec §6, tag 05) holds 15 characters.
            out.add("Số điện thoại quá dài để ghi lên thẻ (tối đa 15 ký tự, kể cả dấu +).");
        }
        if (m.memberType() == null || !LibraryApi.MEMBER_TYPES.contains(m.memberType())) {
            out.add("Chưa chọn loại thành viên.");
        }
        return out;
    }
}
