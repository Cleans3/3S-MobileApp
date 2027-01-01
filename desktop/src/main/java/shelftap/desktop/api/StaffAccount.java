package shelftap.desktop.api;

import java.time.Instant;

/** A row of {@code GET /api/admin/staff}; never carries a password. */
public record StaffAccount(String staffId, String username, String role, boolean active, Instant createdAt) {
}
