package shelftap.desktop.api;

import java.time.Instant;

/**
 * {@code Ticket} of the desk endpoints (server/API.md). {@code report} is the OPEN lost/damaged report, {@code charges} the
 * suggested amounts of a decision (only while BORROWED); both are null otherwise.
 */
public record Ticket(String ticketId, String code, String status, String memberId, String titleId, String title,
                     String barcode, String loanId, Instant holdUntil, Report report, Charges charges) {
    /** {@code kind} LOST or DAMAGED, {@code source} MEMBER or SYSTEM. */
    public record Report(String kind, String source, Instant reportedAt) {
    }

    public record Charges(long lostVnd, long majorVnd, long minorVnd) {
    }
}
