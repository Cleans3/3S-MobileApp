package shelftap.desktop.api;

import java.time.LocalDate;

/** {@code Me} shape of {@code server/API.md}, with the wallet fields (balance is kept on the server, never on the card). */
public record Me(String memberId, String fullName, String email, String memberType, String status,
                 boolean historyEnabled, boolean mustChangePassword,
                 long balanceVnd, LocalDate feePaidUntil, long annualFeeVnd) {
}
