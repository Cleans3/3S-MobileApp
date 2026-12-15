package shelftap.server.card;

import org.springframework.stereotype.Component;
import shelftap.server.config.ShelfTapProperties;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

/** The cryptographic duties of the card contract (card-spec §2): admin-key derivation, the C4 admin response and the C7 signature check. */
@Component
public class CardCrypto {
    private final byte[] master;

    CardCrypto(ShelfTapProperties props) {
        this.master = props.master().keyBytes();
    }

    /** K_admin = first 16 bytes of HMAC-SHA256(K_master, "ShelfTap-admin" || cardId). Derived on demand, never stored. */
    public byte[] adminKey(String cardId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(master, "HmacSHA256"));
            mac.update("ShelfTap-admin".getBytes(StandardCharsets.US_ASCII));
            mac.update(cardIdBytes(cardId));
            return Arrays.copyOf(mac.doFinal(), 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** C4 ADMIN AUTH data: AES-128-ECB(K_admin, challenge). K_admin is wiped here and never leaves the server. */
    public byte[] adminResponse(String cardId, byte[] challenge) {
        byte[] key = adminKey(cardId);
        try {
            Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return aes.doFinal(challenge);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public static byte[] cardIdBytes(String cardId) {
        return HexFormat.of().parseHex(cardId);
    }

    /** ASCII "PIN1": the domain prefix of the PIN-bound signature (card-spec C7-PIN). */
    private static final byte[] PIN_DOMAIN = "PIN1".getBytes(StandardCharsets.US_ASCII);

    /**
     * SHA256withRSA over cardId (8 raw bytes) || nonce (32 bytes), or over "PIN1" || cardId || nonce when {@code pinBound}, exactly what
     * the applet signs. A signature of one kind never verifies as the other. Any failure is a plain false.
     */
    public boolean verify(Card card, byte[] nonce, byte[] signature, boolean pinBound) {
        if (card.publicKeyModulus == null || card.publicKeyExponent == null) {
            return false;
        }
        try {
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, card.publicKeyModulus), new BigInteger(1, card.publicKeyExponent)));
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            if (pinBound) {
                verifier.update(PIN_DOMAIN);
            }
            verifier.update(cardIdBytes(card.cardId));
            verifier.update(nonce);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
