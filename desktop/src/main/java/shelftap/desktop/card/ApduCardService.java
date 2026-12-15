package shelftap.desktop.card;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;

/**
 * {@link CardService} over raw APDUs (card-spec §5). Subclasses only move bytes to a card and back: the jCardSim
 * simulator or a PC/SC reader. All card logic (APDU layout, TLV, padding, chunking, status words) lives here so both
 * share it.
 */
public abstract class ApduCardService implements CardService {
    /** PHOTO WRITE / PHOTO READ chunk size (card-spec §5). */
    public static final int CHUNK = 240;
    /** What the user sees when the applet on the card has no AUTHENTICATE_PIN (INS 64) yet. */
    public static final String UNSUPPORTED_AUTHENTICATE_PIN =
            "Thẻ này chưa hỗ trợ xác thực gắn với PIN (lệnh AUTHENTICATE_PIN, 80 64). Cần applet mới hơn trên thẻ.";
    /** Largest JPEG the card takes: 8191 bytes, so the padded length is at most 8192. */
    public static final int MAX_PHOTO = 8191;

    /** Sends one command APDU and returns the raw response (data ‖ SW1 SW2). */
    protected abstract byte[] transmit(byte[] command);

    /** Re-selects the applet; the card clears pinOk/adminOk/DK in select(). */
    protected abstract void select();

    private Apdu.Response send(byte[] command) {
        return Apdu.Response.parse(transmit(command));
    }

    /** Sends a command whose data holds a PIN or K_admin, then wipes the command and the given secret buffers. */
    private Apdu.Response sendSecret(byte[] command, byte[]... secrets) {
        try {
            return send(command);
        } finally {
            Arrays.fill(command, (byte) 0);
            for (byte[] s : secrets) {
                Arrays.fill(s, (byte) 0);
            }
        }
    }

    @Override
    public synchronized CardStatus status() {
        return CardStatus.parse(send(Apdu.command(Apdu.INS_GET_STATUS, 0, 0, 13)).require());
    }

    @Override
    public synchronized void issue(byte[] cardId, String pin, byte[] kAdmin) {
        if (cardId == null || cardId.length != 8) {
            throw new IllegalArgumentException("cardId phải dài 8 byte");
        }
        if (kAdmin == null || kAdmin.length != 16) {
            throw new IllegalArgumentException("K_admin phải dài 16 byte");
        }
        byte[] pinBytes = Apdu.pinBytes(pin);
        byte[] data = new byte[30];
        System.arraycopy(cardId, 0, data, 0, 8);
        System.arraycopy(pinBytes, 0, data, 8, 6);
        System.arraycopy(kAdmin, 0, data, 14, 16);
        sendSecret(Apdu.command(Apdu.INS_ISSUE, 0, 0, data), data, pinBytes).require();
    }

    @Override
    public synchronized PinResult verifyPin(String pin) {
        byte[] p = Apdu.pinBytes(pin);
        return Apdu.pinResult(sendSecret(Apdu.command(Apdu.INS_VERIFY_PIN, 0, 0, p), p).sw());
    }

    @Override
    public synchronized PinResult changePin(String oldPin, String newPin) {
        byte[] oldP = Apdu.pinBytes(oldPin);
        byte[] newP = Apdu.pinBytes(newPin);
        byte[] data = new byte[12];
        System.arraycopy(oldP, 0, data, 0, 6);
        System.arraycopy(newP, 0, data, 6, 6);
        return Apdu.pinResult(sendSecret(Apdu.command(Apdu.INS_CHANGE_PIN, 0, 0, data), data, oldP, newP).sw());
    }

    @Override
    public synchronized byte[] adminChallenge() {
        return send(Apdu.command(Apdu.INS_GET_CHALLENGE, 0, 0, 16)).require();
    }

    @Override
    public synchronized void adminRespond(byte[] response) {
        send(Apdu.command(Apdu.INS_ADMIN_AUTH, 0, 0, response)).require();
    }

    /** AES-128-ECB(K_admin, challenge), what the server answers in C4; the card simulators and tests use it to check a response. */
    public static byte[] adminResponse(byte[] kAdmin, byte[] challenge) {
        try {
            Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kAdmin, "AES"));
            return aes.doFinal(challenge);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void resetPin(String newPin) {
        byte[] p = Apdu.pinBytes(newPin);
        sendSecret(Apdu.command(Apdu.INS_RESET_PIN, 0, 0, p), p).require();
    }

    @Override
    public synchronized Profile readProfile() {
        return ProfileTlv.decode(send(Apdu.command(Apdu.INS_READ_PROFILE, 0, 0, 255)).require());
    }

    @Override
    public synchronized void writeProfile(Profile profile) {
        send(Apdu.command(Apdu.INS_UPDATE_PROFILE, 0, 0, ProfileTlv.encode(profile))).require();
    }

    @Override
    public synchronized byte[] readPhoto() {
        CardStatus status = status();
        if (!status.pinOk()) {
            throw new CardException(0x6982); // PHOTO READ needs the PIN, also when there is no photo yet
        }
        if (!status.photoComplete() || status.photoLength() == 0) {
            return new byte[0];
        }
        int len = status.photoLength();
        ByteArrayOutputStream out = new ByteArrayOutputStream(len);
        for (int off = 0; off < len; off += CHUNK) {
            byte[] chunk = send(Apdu.command(Apdu.INS_PHOTO_READ, off >> 8, off & 0xFF, CHUNK)).require();
            if (chunk.length != Math.min(CHUNK, len - off)) {
                throw new CardException(CardException.NO_SW, "Khúc ảnh đọc từ thẻ sai độ dài");
            }
            out.writeBytes(chunk);
        }
        return Padding.unpad(out.toByteArray());
    }

    @Override
    public synchronized void writePhoto(byte[] jpeg) {
        if (jpeg.length > MAX_PHOTO) {
            throw new IllegalArgumentException("Ảnh quá lớn: " + jpeg.length + " byte, tối đa " + MAX_PHOTO);
        }
        byte[] padded = Padding.pad(jpeg);
        send(Apdu.command(Apdu.INS_PHOTO_BEGIN, 0, 0, new byte[]{(byte) (padded.length >> 8), (byte) padded.length}))
                .require();
        for (int off = 0; off < padded.length; off += CHUNK) {
            byte[] chunk = Arrays.copyOfRange(padded, off, Math.min(off + CHUNK, padded.length));
            send(Apdu.command(Apdu.INS_PHOTO_WRITE, off >> 8, off & 0xFF, chunk)).require();
        }
    }

    @Override
    public synchronized RSAPublicKey publicKey() {
        byte[] m1 = send(Apdu.command(Apdu.INS_GET_PUBLIC_KEY, 0, 0, 128)).require();
        byte[] m2 = send(Apdu.command(Apdu.INS_GET_PUBLIC_KEY, 1, 0, 128)).require();
        byte[] e = send(Apdu.command(Apdu.INS_GET_PUBLIC_KEY, 2, 0, 3)).require();
        byte[] modulus = Arrays.copyOf(m1, m1.length + m2.length);
        System.arraycopy(m2, 0, modulus, m1.length, m2.length);
        try {
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(new BigInteger(1, modulus), new BigInteger(1, e)));
        } catch (GeneralSecurityException ex) {
            throw new CardException("Khóa công khai trên thẻ không hợp lệ", ex);
        }
    }

    @Override
    public synchronized byte[] authenticate(byte[] nonce) {
        if (nonce.length != 32) {
            throw new IllegalArgumentException("nonce phải dài 32 byte");
        }
        byte[] s1 = send(Apdu.command(Apdu.INS_AUTHENTICATE, 0, 0, nonce, 128)).require();
        byte[] s2 = send(Apdu.command(Apdu.INS_AUTHENTICATE, 1, 0, 128)).require();
        byte[] sig = Arrays.copyOf(s1, s1.length + s2.length);
        System.arraycopy(s2, 0, sig, s1.length, s2.length);
        return sig;
    }

    @Override
    public synchronized byte[] authenticatePin(byte[] nonce) {
        if (nonce.length != 32) {
            throw new IllegalArgumentException("nonce phải dài 32 byte");
        }
        Apdu.Response r1 = send(Apdu.command(Apdu.INS_AUTHENTICATE_PIN, 0, 0, nonce, 128));
        if (r1.sw() == 0x6D00 || r1.sw() == 0x6E00) {
            throw new CardException(r1.sw(), UNSUPPORTED_AUTHENTICATE_PIN);
        }
        byte[] s1 = r1.require();
        byte[] s2 = send(Apdu.command(Apdu.INS_AUTHENTICATE_PIN, 1, 0, 128)).require();
        byte[] sig = Arrays.copyOf(s1, s1.length + s2.length);
        System.arraycopy(s2, 0, sig, s1.length, s2.length);
        return sig;
    }

    @Override
    public synchronized void reinsert() {
        select();
    }
}
