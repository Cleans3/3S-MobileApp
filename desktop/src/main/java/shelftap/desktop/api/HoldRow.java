package shelftap.desktop.api;

import java.time.Instant;

/** {@code HoldRow} of {@code GET /api/desk/holds}: a copy on the holds shelf, waiting for the member who reserved it. */
public record HoldRow(String reservationId, String titleId, String title, String copyId, String barcode, String shelf,
                      String memberId, String fullName, Instant readyAt, Instant holdUntil) {
}
