package shelftap.desktop.api;

import java.time.Instant;

/** {@code Ticket} of {@code server/API.md}: a row of the librarian's loan tickets. Closed tickets carry no member. */
public record Ticket(String loanId, String memberId, String memberName, String title, String barcode, String tagId,
                     String status, long depositVnd, Instant requestedAt, Instant outAt, Instant dueAt,
                     Instant returnedAt, Instant expiresAt, int overdueDays) {
    /** List filters of {@code GET /api/desk/tickets}. */
    public static final String OVERDUE = "OVERDUE";
    public static final String CLOSED = "CLOSED";
}
