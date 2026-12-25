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
     * resulting {@code MEMBER} tokens in RAM (possession of the card only, {@code amr = ["card"]}).
     */
    default void cardAuth(String cardId, byte[] nonce, byte[] signature) {
        cardAuth(cardId, nonce, signature, false);
    }

    /**
     * As {@link #cardAuth(String, byte[], byte[])}; with {@code pinBound} the signature is the card's AUTHENTICATE_PIN
     * one over {@code "PIN1" ‖ cardId ‖ nonce} and the request says {@code mode = CARD_PIN}, so the server issues the token
     * with {@code amr = ["card","pin"]} that money routes require. Needs a fresh {@link #cardChallenge} nonce.
     */
    void cardAuth(String cardId, byte[] nonce, byte[] signature, boolean pinBound);

    /** True when this session currently holds an active member token in RAM. */
    boolean isActive();

    /** {@code GET /api/me}. */
    Me me();

    /** {@code GET /api/me/loans}: current open loans. */
    List<Loan> myLoans();

    /** {@code GET /api/me/fines}. */
    List<Fine> myFines();

    /** {@code GET /api/me/reservations}: a card session gets only the WAITING and READY ones. */
    List<Reservation> myReservations();

    /** {@code GET /api/me/bills}: what the member owes now. */
    Bills bills();

    /** {@code POST /api/me/bills/pay}: pays everything owed from the balance, all or nothing; needs a PIN-bound login. */
    Bills payBills();

    /** {@code POST /api/me/topups { settle: true }}: a QR top-up of exactly what is short; paying it pays the bills. */
    Topup createSettleTopup();

    /** {@code POST /api/loans { tagId }}: self-checkout; the server decides. */
    Loan borrow(String tagId);

    /** {@code POST /api/loans/{loanId}/renew}. */
    Loan renew(String loanId);

    /** {@code POST /api/me/returns { tagId }}: returns an open loan owned by this member. */
    ReturnResult returnBook(String tagId);

    /**
     * {@code POST /api/cards/{cardId}/blocked}: tells the server that the card was blocked after 3 wrong PINs. It needs no
     * session (the kiosk has none then: the PIN failed, and the server refuses a plain card login from a device that never
     * signed in with a password, SEC-119). The card's plain signature over {@code cardId ‖ nonce}, with a fresh
     * {@link #cardChallenge} nonce, proves possession; no librarian login is needed either.
     */
    void reportBlocked(String cardId, byte[] nonce, byte[] signature);

    /** {@code GET /api/me/wallet}: balance, annual fee status and the 20 newest transactions. */
    Wallet wallet();

    /** {@code POST /api/me/topups { amountVnd }}: starts a simulated QR top-up (10 000 to 2 000 000 VND, valid 10 min). */
    Topup createTopup(long amountVnd);

    /** {@code GET /api/me/topups/{topupId}}. */
    Topup topupStatus(String topupId);

    /**
     * {@code POST /api/dev/topups/{topupId}/confirm}: dev profile only, simulates the bank's "transfer received"
     * callback. Needs the bearer of the member who owns the top-up and a password or PIN-bound login ({@code amr} {@code pwd}
     * or {@code pin}); a possession-only card login gets {@code 403 STEP_UP_REQUIRED}, another member's top-up is refused.
     */
    Topup devConfirmTopup(String topupId);

    /** {@code POST /api/me/fines/{fineId}/pay-from-balance}. */
    Fine payFineFromBalance(String fineId);

    /** Drops tokens from RAM immediately and calls {@code POST /api/auth/logout} (best effort). */
    void logout();
}
