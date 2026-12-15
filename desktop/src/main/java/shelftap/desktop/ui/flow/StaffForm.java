package shelftap.desktop.ui.flow;

import shelftap.desktop.api.LibraryApi;

import java.util.ArrayList;
import java.util.List;

/** Client-side checks of the staff-account forms (admin tab); the server's password rules are the same as the member's. */
public final class StaffForm {
    public static final int PASSWORD_MIN = 15;
    public static final int PASSWORD_MAX = 128;

    private StaffForm() {
    }

    /** The problem with a new password, or null when it can be sent. */
    public static String passwordProblem(String password) {
        if (password == null || password.length() < PASSWORD_MIN || password.length() > PASSWORD_MAX) {
            return "Mật khẩu phải dài từ " + PASSWORD_MIN + " đến " + PASSWORD_MAX + " ký tự.";
        }
        return null;
    }

    public static List<String> createProblems(String username, String password, String role) {
        List<String> out = new ArrayList<>();
        String name = username == null ? "" : username.strip();
        if (name.length() < 3 || name.length() > 50) {
            out.add("Tên đăng nhập phải dài từ 3 đến 50 ký tự.");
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
