package shelftap.desktop.card;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;

/**
 * In-memory card for UI work without jCardSim. Mirrors the applet's observable behaviour (card-spec §3–§5): 3 PIN
 * tries, BLOCKED after the third wrong one, admin challenge-response and reset, session cleared on reinsert, the same
 * status words. It does not encrypt anything; use {@link JcardsimCardService} to exercise the real applet.
 */
public final class FakeCardService implements SimulatedCard {
    private static final int MAX_TRIES = 3;
    private final SecureRandom random = new SecureRandom();

    private volatile boolean present; // like the jCardSim simulator, the reader starts empty
    private boolean active;
    private byte[] cardId = new byte[8];
    private byte[] pin;
    private byte[] kAdmin;
    private int triesLeft;
    private byte[] profile;          // padded TLV
    private byte[] photo;            // padded JPEG, complete
    private KeyPair keyPair;

    // session
    private boolean pinOk;
    private boolean adminOk;
    private byte[] challenge;

    @Override
    public boolean isPresent() {
        return present;
    }

    @Override
    public void setPresent(boolean present) {
        this.present = present;
    }

    private void requirePresent() {
        if (!present) {
            throw CardException.noCard();
        }
    }

    @Override
    public synchronized CardStatus status() {
        requirePresent();
        CardStatus.State state = !active ? CardStatus.State.BLANK
                : triesLeft == 0 ? CardStatus.State.BLOCKED : CardStatus.State.ACTIVE;
        return new CardStatus(cardId, state, active ? triesLeft : MAX_TRIES, pinOk, adminOk, active,
                photo != null, photo == null ? 0 : photo.length);
    }

    @Override
    public synchronized void issue(byte[] cardId, String pin, byte[] kAdmin) {
        requirePresent();
        if (cardId == null || cardId.length != 8 || kAdmin == null || kAdmin.length != 16) {
            throw new IllegalArgumentException("cardId phải dài 8 byte, K_admin 16 byte");
        }
        byte[] p = Apdu.pinBytes(pin);
        if (active) {
            throw new CardException(0x6985);
        }
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048, random);
            keyPair = gen.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        this.cardId = cardId.clone();
        this.kAdmin = kAdmin.clone();
        this.pin = p;
        triesLeft = MAX_TRIES;
        active = true;
        pinOk = true;
    }

    @Override
    public synchronized PinResult verifyPin(String pin) {
        requirePresent();
        byte[] p = Apdu.pinBytes(pin);
        requireActive();
        return check(p);
    }

    private PinResult check(byte[] p) {
        if (triesLeft == 0) {
            return PinResult.blocked(); // the card answers 6983 without touching the counter
        }
        triesLeft--;
        if (MessageDigest.isEqual(p, pin)) {
            triesLeft = MAX_TRIES;
            pinOk = true;
            return PinResult.ok();
        }
        pinOk = false;
        return triesLeft == 0 ? PinResult.blocked() : PinResult.wrong(triesLeft);
    }

    @Override
    public synchronized PinResult changePin(String oldPin, String newPin) {
        requirePresent();
        byte[] oldP = Apdu.pinBytes(oldPin);
        byte[] newP = Apdu.pinBytes(newPin);
        requireActive();
        PinResult r = check(oldP);
        if (r.isOk()) {
            pin = newP;
        }
        return r;
    }

    @Override
    public synchronized byte[] adminChallenge() {
        requirePresent();
        requireActive();
        challenge = new byte[16];
        random.nextBytes(challenge);
        return challenge.clone();
    }

    @Override
    public synchronized void adminRespond(byte[] response) {
        requirePresent();
        if (challenge == null) {
            throw new CardException(0x6985);
        }
        byte[] expected = ApduCardService.adminResponse(kAdmin, challenge);
        challenge = null; // single use, consumed whether it matches or not
        if (response == null || response.length != 16) {
            throw new CardException(0x6700);
        }
        if (!MessageDigest.isEqual(expected, response)) {
            throw new CardException(0x6982);
        }
        adminOk = true;
    }

    @Override
    public synchronized void resetPin(String newPin) {
        requirePresent();
        byte[] p = Apdu.pinBytes(newPin);
        if (!adminOk) {
            throw new CardException(0x6982);
        }
        pin = p;
        triesLeft = MAX_TRIES;
        pinOk = true;
    }

    @Override
    public synchronized Profile readProfile() {
        requirePresent();
        requirePin();
        if (profile == null) {
            throw new CardException(0x6A88);
        }
        return ProfileTlv.decode(profile);
    }

    @Override
    public synchronized void writeProfile(Profile p) {
        requirePresent();
        requirePinOrAdmin();
        profile = ProfileTlv.encode(p);
    }

    @Override
    public synchronized byte[] readPhoto() {
        requirePresent();
        requirePin();
        return photo == null ? new byte[0] : Padding.unpad(photo);
    }

    @Override
    public synchronized void writePhoto(byte[] jpeg) {
        requirePresent();
        requirePinOrAdmin();
        if (jpeg.length > ApduCardService.MAX_PHOTO) {
            throw new IllegalArgumentException("Ảnh quá lớn: " + jpeg.length + " byte, tối đa " + ApduCardService.MAX_PHOTO);
        }
        photo = Padding.pad(jpeg);
    }

    @Override
    public synchronized RSAPublicKey publicKey() {
        requirePresent();
        requireActive();
        return (RSAPublicKey) keyPair.getPublic();
    }

    @Override
    public synchronized byte[] authenticate(byte[] nonce) {
        requirePresent();
        if (nonce.length != 32) {
            throw new IllegalArgumentException("nonce phải dài 32 byte"); // as ApduCardService
        }
        requireActive();
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initSign(keyPair.getPrivate());
            s.update(cardId);
            s.update(nonce);
            return s.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized byte[] authenticatePin(byte[] nonce) {
        requirePresent();
        if (nonce.length != 32) {
            throw new IllegalArgumentException("nonce phải dài 32 byte");
        }
        requireActive();
        requirePin(); // the applet answers 6982 until VERIFY PIN succeeded in this session
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initSign(keyPair.getPrivate());
            s.update("PIN1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            s.update(cardId);
            s.update(nonce);
            return s.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void reinsert() {
        requirePresent();
        pinOk = false;
        adminOk = false;
        challenge = null;
    }

    @Override
    public synchronized void newBlankCard() {
        active = false;
        cardId = new byte[8];
        pin = null;
        kAdmin = null;
        triesLeft = MAX_TRIES;
        profile = null;
        photo = null;
        keyPair = null;
        pinOk = false;
        adminOk = false;
        challenge = null;
    }

    private void requireActive() {
        if (!active) {
            throw new CardException(0x6985);
        }
    }

    private void requirePin() {
        if (!pinOk) {
            throw new CardException(0x6982);
        }
    }

    private void requirePinOrAdmin() {
        if (!pinOk && !adminOk) {
            throw new CardException(0x6982);
        }
    }

    @Override
    public String toString() {
        return "FakeCardService[cardId=" + java.util.HexFormat.of().formatHex(cardId) + ", active=" + active
                + ", triesLeft=" + triesLeft + ", profile=" + (profile != null) + ", photo="
                + (photo == null ? 0 : photo.length) + "]";
    }
}
