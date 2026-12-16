package shelftap.desktop.api;

import java.time.Instant;

/**
 * {@code StaffItem} of {@code GET /api/staff}. {@code role} is {@link LibraryApi#ROLE_LIBRARIAN} or
 * {@link LibraryApi#ROLE_ADMIN}. {@code email} is null for an account created before emails were collected.
 * {@code emailSent} is only meaningful in the {@code POST /api/staff} answer (did the password mail go out); it is false
 * in every other answer.
 */
public record StaffItem(String staffId, String username, String email, String role, boolean active, Instant createdAt,
                        boolean emailSent) {
}
