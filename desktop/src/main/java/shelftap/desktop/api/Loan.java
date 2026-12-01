package shelftap.desktop.api;

import java.time.Instant;

/** {@code Loan} shape of {@code server/API.md}. */
public record Loan(String loanId, String copyId, String titleId, String title, String barcode,
                   Instant outAt, Instant dueAt, Instant returnedAt, int renewals, boolean renewable) {
}
