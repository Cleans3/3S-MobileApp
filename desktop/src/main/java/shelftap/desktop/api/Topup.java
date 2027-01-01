package shelftap.desktop.api;

import java.time.Instant;

/**
 * {@code Topup} shape of {@code server/API.md}. {@code qrPayload} is the simulated string
 * {@code SHELFTAP-TOPUP|<topupId>|<amountVnd>}, not a real VietQR.
 */
public record Topup(String topupId, long amountVnd, String qrPayload, String status, Instant expiresAt, Instant paidAt) {
    public static final String PENDING = "PENDING";
    public static final String PAID = "PAID";
    public static final String EXPIRED = "EXPIRED";

    public boolean isPaid() {
        return PAID.equals(status);
    }

    public boolean isExpired() {
        return EXPIRED.equals(status);
    }
}
