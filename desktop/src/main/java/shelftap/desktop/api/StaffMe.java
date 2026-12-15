package shelftap.desktop.api;

/** {@code StaffMe} of {@code GET /api/staff/me}: who the server thinks is logged in. */
public record StaffMe(String staffId, String username, String role) {
    public boolean isAdmin() {
        return LibraryApi.ROLE_ADMIN.equals(role);
    }
}
