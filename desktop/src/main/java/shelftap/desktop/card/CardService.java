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
     * C1 ISSUE: stores cardId (8 bytes), the card's default PIN (6 digits) and K_admin (16 bytes), generates the key
     * pair and activates the card. The issuing session may write profile and photo; afterwards the default PIN opens
     * nothing but CHANGE PIN until the member changes it (card-spec v3, status word 6984).
     * Fails with 6985 if the card is already issued.
     */
    void issue(byte[] cardId, String pin, byte[] kAdmin);

    /** C2 VERIFY PIN. Returns OK, WRONG(triesLeft) or BLOCKED; a 3rd wrong PIN returns BLOCKED. */
    PinResult verifyPin(String pin);

    /** C3 CHANGE PIN. The old PIN is checked like VERIFY and counts as a try; a malformed new PIN throws 6A80. */
    PinResult changePin(String oldPin, String newPin);

    /** C4 GET CHALLENGE for staff maintenance (lock, unlock, profile and photo); same as {@code adminChallenge(false)}. */
    default byte[] adminChallenge() {
        return adminChallenge(false);
    }

    /**
     * C4 GET CHALLENGE: 16 single-use bytes; the server computes the response (card-spec §5.1). With {@code pinReset}
     * the card writes purpose {@code 01} into byte 0 (card-spec v3), the server answers it only for role ADMIN, and
     * only an admin login made with it allows RESET PIN.
     */
    byte[] adminChallenge(boolean pinReset);

    /** C4 ADMIN AUTH with a response computed elsewhere (the server). Wrong response throws 6982. */
    void adminRespond(byte[] response);

    /**
     * C4 RESET PIN (needs an admin login made with {@code adminChallenge(true)}): sets the new PIN as a default PIN
     * (the member must change it before using the card, flags b5), tries back to 3.
     */
    void resetPin(String newPin);

    /**
     * C4 SET LOCK (needs admin login, card-spec v2 §5): {@code true} locks the card and clears any open PIN session;
     * {@code false} unlocks the card and restores 3 PIN tries while keeping the existing PIN.
     */
    void setLock(boolean lock);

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

    /** Pull the card and put it back: re-select the applet, which ends the session (PIN and admin login are gone). */
    void reinsert();
}
