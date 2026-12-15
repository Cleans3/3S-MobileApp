package shelftap.desktop.api;

import java.util.Map;

/** {@code Policy} of {@code GET /api/policy}: the loan and fee rules, read-only (SPEC §6.2: set in server config). */
public record Policy(int loanDays, int maxLoans, int maxRenewals, long finePerDayVnd, Map<String, Long> annualFeeVnd) {
    public Policy {
        annualFeeVnd = annualFeeVnd == null ? Map.of() : Map.copyOf(annualFeeVnd);
    }
}
