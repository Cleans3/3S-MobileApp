package shelftap.desktop.api;

import java.util.List;

/**
 * Member card-login session (kiosk): authenticates the card via C7 ({@code POST /api/cards/{cardId}/challenge} and
 * {@code POST /api/cards/{cardId}/auth}), holds the {@code MEMBER} bearer/refresh tokens strictly in RAM, and calls
 * the member circulation endpoints of {@code server/API.md}.
 *
 * <p>PIN is never passed to this interface or sent to the server. Every method blocks, so the UI runs them off the
 * JavaFX thread.
 */
public interface MemberSession {
    /** {@code POST /api/cards/{cardId}/challenge}: returns 32 random nonce bytes (single use, 60 s). */
    byte[] cardChallenge(String cardId);

    /**
     * {@code POST /api/cards/{cardId}/auth}: sends the card's RSA signature over {@code cardId ‖ nonce} and stores the
     * resulting {@code MEMBER} tokens in RAM.
     */
    void cardAuth(String cardId, byte[] nonce, byte[] signature);

    /** True when this session currently holds an active member token in RAM. */
    boolean isActive();

    /** {@code GET /api/me}. */
    Me me();

    /** {@code GET /api/me/loans}: current open loans. */
    List<Loan> myLoans();

    /** {@code GET /api/me/fines}. */
    List<Fine> myFines();

    /** {@code POST /api/loans { tagId }}: self-checkout; the server decides. */
    Loan borrow(String tagId);

    /** {@code POST /api/loans/{loanId}/renew}. */
    Loan renew(String loanId);

    /** {@code POST /api/me/returns { tagId }}: returns an open loan owned by this member. */
    ReturnResult returnBook(String tagId);

    /** Drops tokens from RAM immediately and calls {@code POST /api/auth/logout} (best effort). */
    void logout();
}
