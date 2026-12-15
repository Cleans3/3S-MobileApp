package shelftap.desktop.api;

import java.time.Instant;

/** {@code StaffItem} of {@code GET /api/staff}. {@code role} is {@link LibraryApi#ROLE_LIBRARIAN} or {@link LibraryApi#ROLE_ADMIN}. */
public record StaffItem(String staffId, String username, String role, boolean active, Instant createdAt) {
}
