package shelftap.desktop.ui.flow;

import shelftap.desktop.api.LibraryApi;

import java.util.ArrayList;
import java.util.List;

/** Client-side checks of the staff-account forms (admin tab); the server's password rules are the same as the member's. */
public final class StaffForm {
    public static final int PASSWORD_MIN = 8;
    public static final int PASSWORD_MAX = 128;
    /** The server's username rule: 3 to 50 of letters, digits, dot, underscore and dash. */
    public static final java.util.regex.Pattern USERNAME = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{3,50}");
    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private StaffForm() {
    }

    /** The problem with a new password, or null when it can be sent. */
    public static String passwordProblem(String password) {
        if (password == null || password.length() < PASSWORD_MIN || password.length() > PASSWORD_MAX) {
            return "Mật khẩu phải dài từ " + PASSWORD_MIN + " đến " + PASSWORD_MAX + " ký tự.";
        }
        return null;
    }

    /** Problems with the own-password change form, empty when it can be sent. */
    public static List<String> changeProblems(String current, String next, String repeat) {
        List<String> out = new ArrayList<>();
        if (current == null || current.isEmpty()) {
            out.add("Vui lòng nhập mật khẩu hiện tại.");
        }
        String weak = passwordProblem(next);
        if (weak != null) {
            out.add(weak);
        } else if (next.equals(current)) {
            out.add("Mật khẩu mới phải khác mật khẩu hiện tại.");
        } else if (!next.equals(repeat)) {
            out.add("Hai lần nhập mật khẩu mới không giống nhau.");
        }
        return out;
    }

    public static List<String> createProblems(String username, String email, String password, String role) {
        List<String> out = new ArrayList<>();
        String name = username == null ? "" : username.strip();
        if (!USERNAME.matcher(name).matches()) {
            out.add("Tên đăng nhập dài 3 đến 50 ký tự, chỉ gồm chữ không dấu, chữ số, dấu chấm, gạch dưới và gạch ngang.");
        }
        String mail = email == null ? "" : email.strip();
        if (!EMAIL.matcher(mail).matches() || mail.length() > 254) {
            out.add("Email không hợp lệ.");
        }
        String weak = passwordProblem(password);
        if (weak != null) {
            out.add(weak);
        }
        if (!LibraryApi.STAFF_ROLES.contains(role)) {
            out.add("Chưa chọn vai trò.");
        }
        return out;
    }

    /** What the desk says after creating an account: where the password went, or to hand it over. */
    public static String emailResult(String email, boolean emailSent) {
        return emailSent ? "Đã gửi mật khẩu tới " + email
                : "Không gửi được email — hãy đưa mật khẩu cho người dùng";
    }

    /** Vietnamese label of a staff role. */
    public static String roleLabel(String role) {
        if (role == null) {
            return "";
        }
        return switch (role) {
            case LibraryApi.ROLE_ADMIN -> "Quản trị viên";
            case LibraryApi.ROLE_LIBRARIAN -> "Thủ thư";
            default -> role;
        };
    }
}
