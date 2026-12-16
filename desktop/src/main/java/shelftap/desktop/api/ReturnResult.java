package shelftap.desktop.api;

/**
 * {@code ReturnResult} shape of {@code server/API.md}: returned loan plus overdue fine if any. {@code held}: the copy is now held for a
 * reservation (it goes on the holds shelf). {@code heldFor} names the member, on the desk route only (null for a member's own return).
 */
public record ReturnResult(Loan loan, Fine fine, boolean held, HeldFor heldFor) {
    public ReturnResult(Loan loan, Fine fine) {
        this(loan, fine, false, null);
    }
}
