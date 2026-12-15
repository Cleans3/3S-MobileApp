package shelftap.desktop.api;

import java.time.Instant;

/** {@code OverdueRow} of {@code GET /api/reports/overdue}. */
public record OverdueRow(String loanId, String memberId, String fullName, String title, String barcode, Instant dueAt,
                         int daysOverdue) {
}
