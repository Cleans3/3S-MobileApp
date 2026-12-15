package shelftap.desktop.card;

import java.security.interfaces.RSAPublicKey;

/**
 * The desktop's only way to talk to a ShelfTap library card. One method per card function of
 * smart-card/card-spec.md §5 (C1–C10). Every card error is a {@link CardException} carrying the status word.
 * Implementations are thread-safe: each call runs its APDUs without interleaving with another call.
 */
public interface CardService {

    /**
     * True while a card is in the reader (or on it). Not an APDU: it asks the reader or the simulator, so it works
     * with no card. While it is false every card command fails with a {@link CardException} "Chưa có thẻ".
     */
    boolean isPresent();

    /** C8 GET STATUS. Works on a blank card and while the PIN is blocked. */
    CardStatus status();

    /**
     * C1 ISSUE: stores cardId (8 bytes), the member's first PIN (6 digits) and K_admin (16 bytes), generates the key
     * pair and activates the card. The new PIN is left validated, so the same session can write profile and photo.
     * Fails with 6985 if the card is already issued.
     */
    void issue(byte[] cardId, String pin, byte[] kAdmin);

    /** C2 VERIFY PIN. Returns OK, WRONG(triesLeft) or BLOCKED; a 3rd wrong PIN returns BLOCKED. */
    PinResult verifyPin(String pin);

    /** C3 CHANGE PIN. The old PIN is checked like VERIFY and counts as a try; a malformed new PIN throws 6A80. */
    PinResult changePin(String oldPin, String newPin);

    /** C4 GET CHALLENGE: 16 single-use bytes; the server computes the response (card-spec §5.1). */
    byte[] adminChallenge();

    /** C4 ADMIN AUTH with a response computed elsewhere (the server). Wrong response throws 6982. */
    void adminRespond(byte[] response);

    /** C4 RESET PIN (needs admin login): sets the new PIN, tries back to 3, and validates it. */
    void resetPin(String newPin);

    /** C5 READ PROFILE (needs PIN). Throws 6A88 if no profile is stored. */
    Profile readProfile();

    /** C6 UPDATE PROFILE (needs PIN or admin). */
    void writeProfile(Profile profile);

    /** C10 PHOTO READ ×n (needs PIN). Returns the JPEG without padding, or an empty array if no complete photo. */
    byte[] readPhoto();

    /** C9 PHOTO BEGIN + PHOTO WRITE ×n in 240-byte chunks (needs PIN or admin). The JPEG must be at most 8191 bytes. */
    void writePhoto(byte[] jpeg);

    /** C7 GET PUBLIC KEY ×3, for the issue flow (card-spec §8 step 4). */
    RSAPublicKey publicKey();

    /** C7 AUTHENTICATE ×2: SHA256withRSA signature over cardId ‖ nonce (nonce is 32 bytes from the server). */
    byte[] authenticate(byte[] nonce);

    /**
     * AUTHENTICATE_PIN ×2 ({@code 80 64 00 00} with the nonce, then {@code 80 64 01 00}): SHA256withRSA signature over the
     * ASCII {@code "PIN1"} ‖ cardId ‖ nonce. Only works after {@link #verifyPin} in this card session (else 6982), so the
     * server can tell that the PIN was typed. A card whose applet predates the command answers 6D00, which surfaces as a
     * {@link CardException} saying so.
     */
    byte[] authenticatePin(byte[] nonce);

    /** Pull the card and put it back: re-select the applet, which ends the session (PIN and admin login are gone). */
    void reinsert();
}
