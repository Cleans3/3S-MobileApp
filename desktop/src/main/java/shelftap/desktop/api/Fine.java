package shelftap.desktop.api;

import java.time.Instant;

/** {@code Fine} shape of {@code server/API.md}. */
public record Fine(String fineId, String loanId, int amountVnd, Instant paidAt, String kind) {
    public boolean isUnpaid() {
        return paidAt == null;
    }
}
