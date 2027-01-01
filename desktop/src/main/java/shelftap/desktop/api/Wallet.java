package shelftap.desktop.api;

import java.time.LocalDate;
import java.util.List;

/** {@code Wallet} shape of {@code server/API.md}: balance, fee status and the 20 newest transactions. */
public record Wallet(long balanceVnd, LocalDate feePaidUntil, long annualFeeVnd, List<WalletTx> transactions) {
    public Wallet {
        transactions = transactions == null ? List.of() : List.copyOf(transactions);
    }

    /** True when the annual fee is past due on {@code today} (and the member owes a fee at all). */
    public boolean feeDue(LocalDate today) {
        return feePaidUntil != null && feePaidUntil.isBefore(today);
    }
}
