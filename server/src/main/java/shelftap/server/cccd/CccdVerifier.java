package shelftap.server.cccd;

import org.bouncycastle.asn1.icao.DataGroupHash;
import org.bouncycastle.asn1.icao.LDSSecurityObject;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.SignerInformation;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.crypto.Digest;
import org.bouncycastle.crypto.digests.SHA1Digest;
import org.bouncycastle.crypto.digests.SHA224Digest;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.digests.SHA384Digest;
import org.bouncycastle.crypto.digests.SHA512Digest;
import org.bouncycastle.crypto.engines.RSAEngine;
import org.bouncycastle.crypto.params.AsymmetricKeyParameter;
import org.bouncycastle.crypto.params.RSAKeyParameters;
import org.bouncycastle.crypto.signers.ISO9796d2Signer;
import org.bouncycastle.crypto.util.PublicKeyFactory;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.util.Selector;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Provider;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ICAO 9303 checks on what a phone read from a chip ID card: passive authentication (parts 10 and 11: EF.SOD is signed by a
 * Document Signer that a trusted CSCA issued, and holds the hashes of DG1 and DG15) and active authentication (part 11: the chip
 * signs our nonce with the private key whose public half is DG15). Every input comes from the client, so any parse or
 * cryptographic error is a refusal. No state, no Spring.
 */
public final class CccdVerifier {
    public enum Reason { BAD_SOD, UNTRUSTED_CSCA, HASH_MISMATCH, BAD_AA }

    public static final class Failure extends Exception {
        public final Reason reason;

        Failure(Reason reason) {
            super(reason.name(), null, false, false);
            this.reason = reason;
        }
    }

    private static final Provider BC = new BouncyCastleProvider();
    private static final Pattern CCCD_NUMBER = Pattern.compile("(?<![0-9])[0-9]{12}(?![0-9])");

    private final List<X509Certificate> trusted;

    /** @param trusted the CSCA certificates a Document Signer may chain to */
    public CccdVerifier(List<X509Certificate> trusted) {
        this.trusted = List.copyOf(trusted);
    }

    /**
     * @param sod, dg1, dg15 the whole files as read from the chip, outer tag included
     * @return the 12-digit CCCD number, or null when the (genuine) chip is not a Vietnamese ID card that carries one
     */
    public String verify(byte[] sod, byte[] dg1, byte[] dg15, byte[] nonce, byte[] signature, Instant now) throws Failure {
        LDSSecurityObject signed = passiveAuthentication(sod, Date.from(now));
        checkHash(signed, 1, dg1);
        checkHash(signed, 15, dg15);
        activeAuthentication(dg15, nonce, signature);
        return cccdNumber(dg1);
    }

    @SuppressWarnings("unchecked")
    private LDSSecurityObject passiveAuthentication(byte[] sod, Date now) throws Failure {
        X509Certificate documentSigner;
        LDSSecurityObject content;
        try {
            CMSSignedData cms = new CMSSignedData(value(sod, 0x77));
            Collection<SignerInformation> signers = cms.getSignerInfos().getSigners();
            if (signers.size() != 1) {
                throw new Failure(Reason.BAD_SOD);
            }
            SignerInformation signer = signers.iterator().next();
            X509CertificateHolder holder = (X509CertificateHolder) cms.getCertificates()
                    .getMatches((Selector<X509CertificateHolder>) signer.getSID()).iterator().next();
            if (!signer.verify(new JcaSimpleSignerInfoVerifierBuilder().setProvider(BC).build(holder))) {
                throw new Failure(Reason.BAD_SOD);
            }
            documentSigner = new JcaX509CertificateConverter().setProvider(BC).getCertificate(holder);
            content = LDSSecurityObject.getInstance(cms.getSignedContent().getContent());
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            throw new Failure(Reason.BAD_SOD);
        }
        requireTrusted(documentSigner, now);
        return content;
    }

    private void requireTrusted(X509Certificate documentSigner, Date now) throws Failure {
        for (X509Certificate csca : trusted) {
            try {
                documentSigner.verify(csca.getPublicKey(), BC);
                documentSigner.checkValidity(now);
                csca.checkValidity(now);
                return;
            } catch (GeneralSecurityException e) {
                // not this anchor
            }
        }
        throw new Failure(Reason.UNTRUSTED_CSCA);
    }

    private static void checkHash(LDSSecurityObject signed, int number, byte[] file) throws Failure {
        try {
            MessageDigest digest = MessageDigest.getInstance(signed.getDigestAlgorithmIdentifier().getAlgorithm().getId(), BC);
            for (DataGroupHash hash : signed.getDatagroupHash()) {
                if (hash.getDataGroupNumber() == number
                        && MessageDigest.isEqual(digest.digest(file), hash.getDataGroupHashValue().getOctets())) {
                    return;
                }
            }
        } catch (GeneralSecurityException e) {
            throw new Failure(Reason.BAD_SOD);
        }
        throw new Failure(Reason.HASH_MISMATCH);
    }

    /**
     * ISO/IEC 9796-2 signature scheme 1: the chip signs M1 (its own random, recovered from the signature) followed by our nonce.
     * The trailer is the one byte BC (SHA-1), or two bytes that name the hash. RSA keys only.
     */
    private static void activeAuthentication(byte[] dg15, byte[] nonce, byte[] signature) throws Failure {
        try {
            AsymmetricKeyParameter key = PublicKeyFactory.createKey(value(dg15, 0x6F));
            if (!(key instanceof RSAKeyParameters rsa)) {
                throw new Failure(Reason.BAD_AA);
            }
            int trailer = new BigInteger(1, signature).modPow(rsa.getExponent(), rsa.getModulus()).intValue() & 0xFFFF;
            boolean implicit = (trailer & 0xFF) == 0xBC;
            Digest digest = implicit ? new SHA1Digest() : switch (trailer) {
                case 0x33CC -> new SHA1Digest();
                case 0x34CC -> SHA256Digest.newInstance();
                case 0x35CC -> new SHA512Digest();
                case 0x36CC -> new SHA384Digest();
                case 0x38CC -> new SHA224Digest();
                default -> throw new Failure(Reason.BAD_AA);
            };
            // The third argument sizes the recovered-message buffer for the trailer; the two-argument constructor assumes two bytes.
            ISO9796d2Signer signer = new ISO9796d2Signer(new RSAEngine(), digest, implicit);
            signer.init(false, rsa);
            signer.updateWithRecoveredMessage(signature);
            signer.update(nonce, 0, nonce.length);
            // A signature that recovers the whole message never covered our nonce.
            if (!signer.verifySignature(signature) || signer.hasFullMessage()) {
                throw new Failure(Reason.BAD_AA);
            }
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            throw new Failure(Reason.BAD_AA);
        }
    }

    /** DG1 of an ID card is a TD1 MRZ (3 lines of 30); the CCCD number is in the optional data of line 1. */
    private static String cccdNumber(byte[] dg1) {
        String mrz;
        try {
            mrz = new String(value(value(dg1, 0x61), 0x5F1F), StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (mrz.length() != 90 || mrz.charAt(0) != 'I' || !mrz.startsWith("VNM", 2)) {
            return null;
        }
        Matcher number = CCCD_NUMBER.matcher(mrz.substring(15, 30));
        return number.find() ? number.group() : null;
    }

    /** The value of the BER TLV at the start of {@code file}, which must carry {@code tag} (one or two bytes). */
    private static byte[] value(byte[] file, int tag) {
        int at = tag > 0xFF ? 2 : 1;
        if (file.length <= at || (tag > 0xFF ? (file[0] & 0xFF) << 8 | file[1] & 0xFF : file[0] & 0xFF) != tag) {
            throw new IllegalArgumentException("unexpected tag");
        }
        int length = file[at++] & 0xFF;
        if (length >= 0x80) {
            int bytes = length & 0x7F;
            if (bytes == 0 || bytes > 3 || bytes > file.length - at) {
                throw new IllegalArgumentException("bad length");
            }
            for (length = 0; bytes > 0; bytes--) {
                length = length << 8 | file[at++] & 0xFF;
            }
        }
        if (length > file.length - at) {
            throw new IllegalArgumentException("truncated");
        }
        return Arrays.copyOfRange(file, at, at + length);
    }
}
