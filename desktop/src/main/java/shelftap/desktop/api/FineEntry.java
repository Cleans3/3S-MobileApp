package shelftap.desktop.api;

import java.time.Instant;

/** {@code FineRow} of {@code GET /api/fines}. {@code memberId} and {@code fullName} are null for an erased member, {@code paidAt} while unpaid. */
public record FineEntry(String fineId, String loanId, String memberId, String fullName, String title, long amountVnd,
                        Instant paidAt, String kind) {
    public boolean isUnpaid() {
        return paidAt == null;
    }
}
