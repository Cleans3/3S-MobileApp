package shelftap.server.member;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import shelftap.server.config.ShelfTapProperties;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Encrypts a member's national ID (CCCD) at rest. One secret, {@code SHELFTAP_PII_KEY}, gives two keys: an AES-256-GCM key for the
 * stored value ({@code member.cccd_enc}: version byte, 12-byte random IV, ciphertext and tag, with the column name as associated data)
 * and an HMAC-SHA-256 key for a blind index ({@code member.cccd_idx}), so "is this CCCD registered" and the staff search by a whole CCCD
 * stay one indexed lookup without the database holding the number. A database dump alone no longer reveals any CCCD; whoever holds the
 * key and the dump still does, and the index lets one confirm a guessed number, which a 12-digit ID does not resist without the key.
 */
@Component
public class PiiCipher {
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] AAD = "member.cccd".getBytes(StandardCharsets.US_ASCII);

    private final SecretKeySpec encKey;
    private final SecretKeySpec indexKey;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public PiiCipher(ShelfTapProperties props) {
        this(props.pii().keyBytes());
    }

    PiiCipher(byte[] master) {
        this.encKey = new SecretKeySpec(derive(master, "shelftap pii cccd encryption v1"), "AES");
        this.indexKey = new SecretKeySpec(derive(master, "shelftap pii cccd index v1"), "HmacSHA256");
    }

    /** HMAC-SHA-256(master, label): one HKDF-Expand block, enough for two independent 32-byte keys. */
    private static byte[] derive(byte[] master, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(master, "HmacSHA256"));
            mac.update(label.getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(new byte[] {1});
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 unavailable", e);
        }
    }

    public byte[] encrypt(String cccd) {
        if (cccd == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(AAD);
            byte[] sealed = c.doFinal(cccd.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[1 + IV_BYTES + sealed.length];
            out[0] = VERSION;
            System.arraycopy(iv, 0, out, 1, IV_BYTES);
            System.arraycopy(sealed, 0, out, 1 + IV_BYTES, sealed.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot encrypt", e);
        }
    }

    public String decrypt(byte[] blob) {
        if (blob == null) {
            return null;
        }
        if (blob.length < 1 + IV_BYTES + TAG_BITS / 8 || blob[0] != VERSION) {
            throw new IllegalStateException("stored CCCD has an unknown format");
        }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, Arrays.copyOfRange(blob, 1, 1 + IV_BYTES)));
            c.updateAAD(AAD);
            return new String(c.doFinal(blob, 1 + IV_BYTES, blob.length - 1 - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("stored CCCD does not decrypt with SHELFTAP_PII_KEY", e);
        }
    }

    /** Blind index of a CCCD (HMAC-SHA-256, 32 bytes). Callers pass the 12 digits as validated, so equal IDs give equal indexes. */
    public byte[] index(String cccd) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(indexKey);
            return mac.doFinal(cccd.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 unavailable", e);
        }
    }
}
