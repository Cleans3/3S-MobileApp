package shelftap.desktop.api;

import java.time.Instant;

/**
 * {@code Loan} shape of {@code server/API.md}. {@code overdueDays} and {@code fineDueVnd}: an open overdue loan's days late and the
 * fine a return now would charge (an estimate; the fine is recorded at the return); 0 otherwise, and from a server without them.
 */
public record Loan(String loanId, String copyId, String titleId, String title, String barcode,
                   Instant outAt, Instant dueAt, Instant returnedAt, int renewals, boolean renewable,
                   int overdueDays, int fineDueVnd, String ticketCode) {
}
