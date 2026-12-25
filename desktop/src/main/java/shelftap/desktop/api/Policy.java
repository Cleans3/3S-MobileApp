package shelftap.desktop.api;

import java.util.Map;

/** {@code Policy} of {@code GET /api/policy}: the loan and fee rules, read-only (SPEC §6.2: set in server config). */
public record Policy(int loanDays, int maxLoans, int maxRenewals, long finePerDayVnd, long annualFeeBaseVnd,
                     Map<String, Integer> discountPercent, Map<String, Long> annualFeeVnd) {
    public Policy {
        discountPercent = discountPercent == null ? Map.of() : Map.copyOf(discountPercent);
        annualFeeVnd = annualFeeVnd == null ? Map.of() : Map.copyOf(annualFeeVnd);
    }
}
