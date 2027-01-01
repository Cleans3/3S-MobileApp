package shelftap.desktop.api;

/**
 * Who is logged in. {@code username} is what the librarian typed at login; {@code staffId} and {@code role}
 * ({@code LIBRARIAN} or {@code ADMIN}) come from the access token's {@code sub} and {@code role} claims. The server's
 * {@code TokenPair} carries no display name, so the UI shows {@code username}.
 */
public record StaffSession(String username, String staffId, String role) {
}
