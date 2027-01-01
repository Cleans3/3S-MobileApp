package shelftap.desktop.api;

import java.time.Instant;

/** {@code Loan} shape of {@code server/API.md}. */
public record Loan(String loanId, String copyId, String titleId, String title, String barcode,
                   Instant outAt, Instant dueAt, Instant returnedAt, int renewals, boolean renewable,
                   String status, long depositVnd, Instant expiresAt) {
    /** Ticket states of SPEC.md §6.3. */
    public static final String PENDING = "PENDING";
    public static final String BORROWED = "BORROWED";
    public static final String RETURNED = "RETURNED";
    public static final String CANCELLED = "CANCELLED";
    public static final String LOST = "LOST";

    public boolean isPending() {
        return PENDING.equals(status);
    }
}
