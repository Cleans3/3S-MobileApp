package shelftap.desktop.api;

/** {@code PopularRow} of {@code GET /api/reports/popular}. */
public record PopularRow(String titleId, String title, long loans) {
}
