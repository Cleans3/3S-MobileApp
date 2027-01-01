package shelftap.desktop.api;

import java.time.Instant;

/**
 * {@code WalletTx} shape of {@code server/API.md}. {@code amountVnd} is positive for a credit and negative for a debit;
 * {@code kind} is {@code TOPUP_QR | TOPUP_CASH | ANNUAL_FEE | FINE_PAYMENT | DEPOSIT_HOLD | DEPOSIT_REFUND}.
 */
public record WalletTx(String txId, long amountVnd, String kind, String refId, long balanceAfter, Instant at) {
    public static final String TOPUP_QR = "TOPUP_QR";
    public static final String TOPUP_CASH = "TOPUP_CASH";
    public static final String ANNUAL_FEE = "ANNUAL_FEE";
    public static final String FINE_PAYMENT = "FINE_PAYMENT";
    public static final String DEPOSIT_HOLD = "DEPOSIT_HOLD";
    public static final String DEPOSIT_REFUND = "DEPOSIT_REFUND";
}
