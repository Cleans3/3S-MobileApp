package shelftap.server.cccd;

import org.bouncycastle.asn1.DEROctetString;
import org.bouncycastle.asn1.icao.DataGroupHash;
import org.bouncycastle.asn1.icao.ICAOObjectIdentifiers;
import org.bouncycastle.asn1.icao.LDSSecurityObject;
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder;
import org.bouncycastle.crypto.Digest;
import org.bouncycastle.crypto.digests.SHA1Digest;
import org.bouncycastle.crypto.engines.RSAEngine;
import org.bouncycastle.crypto.params.RSAKeyParameters;
import org.bouncycastle.crypto.signers.ISO9796d2Signer;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

/**
 * A made-up chip ID card for tests: a CSCA (ECDSA P-384, like Vietnam's), a Document Signer, DG1 with a TD1 MRZ, DG15 with an
 * RSA-2048 key, the EF.SOD that signs their hashes, and the chip's active authentication.
 */
public final class TestChip {
    private static final BouncyCastleProvider BC = new BouncyCastleProvider();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** An issuing state: its CSCA and one Document Signer. */
    public record Authority(X509Certificate csca, KeyPair documentSignerKey, X509Certificate documentSigner) {
        public static Authority create(Instant now) {
            try {
                KeyPairGenerator ec = KeyPairGenerator.getInstance("EC", BC);
                ec.initialize(new ECGenParameterSpec("secp384r1"));
                KeyPair cscaKey = ec.generateKeyPair();
                KeyPair dsKey = rsa();
                X500Name issuer = new X500Name("C=VN,O=Test Commission,CN=CSCA Test");
                X509Certificate csca = certificate(issuer, issuer, cscaKey, cscaKey, now, Duration.ofDays(7300), true);
                X509Certificate ds = certificate(issuer, new X500Name("C=VN,CN=Test DS"), cscaKey, dsKey, now, Duration.ofDays(3650), false);
                return new Authority(csca, dsKey, ds);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        public String cscaPem() {
            try {
                return "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(csca.getEncoded())
                        + "\n-----END CERTIFICATE-----\n";
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        private static X509Certificate certificate(X500Name issuer, X500Name subject, KeyPair signer, KeyPair holder,
                                                   Instant now, Duration life, boolean ca) throws Exception {
            X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(issuer, BigInteger.valueOf(RANDOM.nextInt(1, 1 << 30)),
                    Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(life)), subject, holder.getPublic());
            builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(ca));
            return new JcaX509CertificateConverter().setProvider(BC).getCertificate(builder.build(
                    new JcaContentSignerBuilder("SHA384withECDSA").setProvider(BC).build(signer.getPrivate())));
        }
    }

    public final byte[] dg1;
    public final byte[] dg15;
    public final byte[] sod;
    private final KeyPair chipKey;

    private TestChip(Authority authority, byte[] dg1, byte[] dg15, KeyPair chipKey) {
        this.dg1 = dg1;
        this.dg15 = dg15;
        this.chipKey = chipKey;
        this.sod = sod(authority, dg1, dg15);
    }

    /** A genuine ID card holding this 12-digit number. */
    public static TestChip idCard(Authority authority, String cccd) {
        return withDocument(authority, "ID", cccd);
    }

    public static TestChip withDocument(Authority authority, String documentCode, String cccd) {
        KeyPair chip = rsa();
        String line1 = documentCode + "VNM" + cccd.substring(3) + "0" + cccd + "<<0";
        String line2 = "0001017M4001017VNM<<<<<<<<<<<0";
        String line3 = "NGUYEN<<VAN<AN<<<<<<<<<<<<<<<<";
        byte[] mrz = (line1 + line2 + line3).getBytes(StandardCharsets.US_ASCII);
        return new TestChip(authority, tlv(0x61, tlv(0x5F1F, mrz)), tlv(0x6F, chip.getPublic().getEncoded()), chip);
    }

    /** A genuine chip whose DG15 holds some other public key. */
    public static TestChip withChipKey(Authority authority, String cccd, byte[] subjectPublicKeyInfo) {
        TestChip card = idCard(authority, cccd);
        return new TestChip(authority, card.dg1, tlv(0x6F, subjectPublicKeyInfo), card.chipKey);
    }

    /** INTERNAL AUTHENTICATE as a CCCD answers it: SHA-1 and the implicit trailer. */
    public byte[] sign(byte[] nonce) {
        return sign(nonce, new SHA1Digest(), true);
    }

    public byte[] sign(byte[] nonce, Digest digest, boolean implicitTrailer) {
        try {
            RSAPrivateKey key = (RSAPrivateKey) chipKey.getPrivate();
            ISO9796d2Signer signer = new ISO9796d2Signer(new RSAEngine(), digest, implicitTrailer);
            signer.init(true, new RSAKeyParameters(true, key.getModulus(), key.getPrivateExponent()));
            // M1: the chip's own random, as long as the signature can carry; our nonce is M2.
            byte[] m1 = new byte[256 - digest.getDigestSize() - (implicitTrailer ? 2 : 3)];
            RANDOM.nextBytes(m1);
            signer.update(m1, 0, m1.length);
            signer.update(nonce, 0, nonce.length);
            return signer.generateSignature();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] sod(Authority authority, byte[] dg1, byte[] dg15) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            LDSSecurityObject lds = new LDSSecurityObject(new AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256), new DataGroupHash[] {
                    new DataGroupHash(1, new DEROctetString(sha256.digest(dg1))),
                    new DataGroupHash(15, new DEROctetString(sha256.digest(dg15)))});
            CMSSignedDataGenerator cms = new CMSSignedDataGenerator();
            cms.addSignerInfoGenerator(new JcaSimpleSignerInfoGeneratorBuilder().setProvider(BC)
                    .build("SHA256withRSAandMGF1", authority.documentSignerKey().getPrivate(), authority.documentSigner()));
            cms.addCertificate(new JcaX509CertificateHolder(authority.documentSigner()));
            return tlv(0x77, cms.generate(new CMSProcessableByteArray(ICAOObjectIdentifiers.id_icao_ldsSecurityObject, lds.getEncoded()),
                    true).getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
            rsa.initialize(2048);
            return rsa.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] tlv(int tag, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (tag > 0xFF) {
            out.write(tag >> 8);
        }
        out.write(tag);
        if (value.length > 0xFF) {
            out.write(0x82);
            out.write(value.length >> 8);
        } else if (value.length >= 0x80) {
            out.write(0x81);
        }
        out.write(value.length);
        out.writeBytes(value);
        return out.toByteArray();
    }
}
