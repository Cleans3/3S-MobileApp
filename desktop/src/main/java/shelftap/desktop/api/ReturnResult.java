package shelftap.desktop.api;

/** {@code ReturnResult} shape of {@code server/API.md}: returned loan plus overdue fine if any. */
public record ReturnResult(Loan loan, Fine fine) {
}
