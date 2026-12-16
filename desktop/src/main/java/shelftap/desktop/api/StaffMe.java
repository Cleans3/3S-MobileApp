package shelftap.desktop.api;

/**
 * {@code StaffMe} of {@code GET /api/staff/me}: who the server thinks is logged in. {@code mustChangePassword} is set on
 * an account that was just created or reset: until the password is changed the server refuses every other staff call.
 * {@code email} is null for an account created before emails were collected.
 */
public record StaffMe(String staffId, String username, String email, String role, boolean mustChangePassword) {
    public boolean isAdmin() {
        return LibraryApi.ROLE_ADMIN.equals(role);
    }
}
