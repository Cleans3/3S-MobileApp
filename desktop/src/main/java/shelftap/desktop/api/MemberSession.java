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

    /** {@code POST /api/loans { tagId }}: asks for one book; the ticket is PENDING until a librarian hands it over. */
    Loan borrow(String tagId);

    /** {@code POST /api/loans/{loanId}/renew}. */
    Loan renew(String loanId);

    /** {@code GET /api/me/books/{tagId}}: title and deposit of a scanned book. */
    BookOffer bookOffer(String tagId);

    /**
     * {@code POST /api/me/loan-requests}: asks for every book of the list at once, signed by the card over
     * {@code LOAN|<sorted tagIds joined by ,>|<total deposit>}.
     */
    List<Loan> requestLoans(List<String> tagIds, byte[] nonce, byte[] signature);

    /** {@code GET /api/gate/{tagId}} (header {@code X-Gate-Key}): true only for a book that was handed over. */
    boolean bookMayLeave(String gateKey, String tagId);

    /**
     * {@code POST /api/me/card/blocked}: tells the server that the card of this session was blocked after 3 wrong PINs.
     * The server takes the card from the session, never from the client, so no librarian login is needed.
     */
    void reportBlocked();

    /** {@code GET /api/me/wallet}: balance, annual fee status and the 20 newest transactions. */
    Wallet wallet();

    /** {@code POST /api/me/topups { amountVnd }}: starts a simulated QR top-up (10 000 to 2 000 000 VND, valid 10 min). */
    Topup createTopup(long amountVnd);

    /**
     * {@code POST /api/me/topups} for a card-login session (card-spec v3 §8): {@code nonce} from
     * {@link #cardChallenge} and the card's signature over {@code cardId ‖ SHA-256(nonce ‖ "TOPUP|<amountVnd>")}.
     */
    Topup createTopup(long amountVnd, byte[] nonce, byte[] signature);

    /** {@code GET /api/me/topups/{topupId}}. */
    Topup topupStatus(String topupId);

    /**
     * {@code POST /api/dev/topups/{topupId}/confirm}: dev profile only, simulates the bank's "transfer received"
     * callback. Sent without any token, like a webhook.
     */
    Topup devConfirmTopup(String topupId);

    /** {@code POST /api/me/fines/{fineId}/pay-from-balance}. */
    Fine payFineFromBalance(String fineId);

    /** {@code POST /api/me/fines/{fineId}/pay-from-balance} with the card's signature, bind {@code FINE_PAY|<fineId>}. */
    Fine payFineFromBalance(String fineId, byte[] nonce, byte[] signature);

    /** Drops tokens from RAM immediately and calls {@code POST /api/auth/logout} (best effort). */
    void logout();
}
