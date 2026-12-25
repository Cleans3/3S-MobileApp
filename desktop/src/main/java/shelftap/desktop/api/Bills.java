package shelftap.desktop.api;

import java.time.LocalDate;
import java.util.List;

/** {@code Bills} of server/API.md: what the member owes now, the annual fee first, then fines oldest first. */
public record Bills(List<Bill> items, long totalVnd, long balanceVnd, long shortfallVnd) {
    /** {@code kind} ANNUAL_FEE or FINE; {@code fineKind} OVERDUE, LOST or DAMAGED, null on the annual fee. */
    public record Bill(String kind, String fineKind, String refId, String title, long amountVnd, Integer listPriceVnd,
                       Integer discountPercent, LocalDate since) {
    }

    public Bills {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
