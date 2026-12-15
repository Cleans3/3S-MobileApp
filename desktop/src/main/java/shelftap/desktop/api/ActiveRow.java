package shelftap.desktop.api;

/** {@code ActiveRow} of {@code GET /api/reports/active-members}; members with reading history off are undercounted. */
public record ActiveRow(String memberId, String fullName, long loans) {
}
