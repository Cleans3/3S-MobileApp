package shelftap.desktop.api;

/** {@code Me} shape of {@code server/API.md}. */
public record Me(String memberId, String fullName, String email, String memberType, String status,
                 boolean historyEnabled, boolean mustChangePassword) {
}
