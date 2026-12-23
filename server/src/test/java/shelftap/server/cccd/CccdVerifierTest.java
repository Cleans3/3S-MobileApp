package shelftap.server.cccd;

import org.bouncycastle.crypto.digests.SHA256Digest;
import org.junit.jupiter.api.Test;

import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Passive and active authentication on generated chips; no Spring, no database. */
class CccdVerifierTest {
    static final Instant NOW = Instant.now();
    static final TestChip.Authority STATE = TestChip.Authority.create(NOW);
    static final String CCCD = "001099001234";
    static final TestChip CHIP = TestChip.idCard(STATE, CCCD);
    static final byte[] NONCE = {1, 2, 3, 4, 5, 6, 7, 8};

    final CccdVerifier verifier = new CccdVerifier(List.of(STATE.csca()));

    String verify(byte[] sod, byte[] dg1, byte[] dg15, byte[] signature) throws CccdVerifier.Failure {
        return verifier.verify(sod, dg1, dg15, NONCE, signature, NOW);
    }

    void refused(CccdVerifier.Reason reason, byte[] sod, byte[] dg1, byte[] dg15, byte[] signature) {
        assertEquals(reason, assertThrows(CccdVerifier.Failure.class, () -> verify(sod, dg1, dg15, signature)).reason);
    }

    static byte[] flipped(byte[] bytes, int fromEnd) {
        byte[] copy = bytes.clone();
        copy[copy.length - fromEnd] ^= 1;
        return copy;
    }

    @Test
    void aGenuineChipGivesItsNumber() throws Exception {
        assertEquals(CCCD, verify(CHIP.sod, CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE)));
    }

    @Test
    void aTwoByteTrailerNamesTheHash() throws Exception {
        assertEquals(CCCD, verify(CHIP.sod, CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE, new SHA256Digest(), false)));
    }

    @Test
    void aGenuineDocumentThatIsNotAnIdCardHasNoNumber() throws Exception {
        TestChip passport = TestChip.withDocument(STATE, "P<", CCCD);
        assertNull(verify(passport.sod, passport.dg1, passport.dg15, passport.sign(NONCE)));
    }

    @Test
    void aChangedSodSignatureIsRefused() {
        refused(CccdVerifier.Reason.BAD_SOD, flipped(CHIP.sod, 5), CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE));
    }

    @Test
    void bytesThatAreNoSodAreRefused() {
        refused(CccdVerifier.Reason.BAD_SOD, new byte[] {0x77, 3, 1, 2, 3}, CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE));
        refused(CccdVerifier.Reason.BAD_SOD, new byte[0], CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE));
    }

    /** The SOD is parsed before anything about it is trusted: the deepest nesting that fits the size limit must not blow the stack. */
    @Test
    void aDeeplyNestedSodIsRefused() {
        byte[] nested = new byte[8188];
        for (int i = 0; i < nested.length; i += 2) {
            nested[i] = 0x30;
            nested[i + 1] = (byte) 0x80;
        }
        byte[] sod = new byte[nested.length + 4];
        sod[0] = 0x77;
        sod[1] = (byte) 0x82;
        sod[2] = (byte) (nested.length >> 8);
        sod[3] = (byte) nested.length;
        System.arraycopy(nested, 0, sod, 4, nested.length);
        refused(CccdVerifier.Reason.BAD_SOD, sod, CHIP.dg1, CHIP.dg15, CHIP.sign(NONCE));
    }

    @Test
    void aChipSignedByAnUnknownStateIsRefused() {
        TestChip forged = TestChip.idCard(TestChip.Authority.create(NOW), CCCD);
        refused(CccdVerifier.Reason.UNTRUSTED_CSCA, forged.sod, forged.dg1, forged.dg15, forged.sign(NONCE));
    }

    @Test
    void anExpiredDocumentSignerIsRefused() {
        CccdVerifier.Failure failure = assertThrows(CccdVerifier.Failure.class,
                () -> verifier.verify(CHIP.sod, CHIP.dg1, CHIP.dg15, NONCE, CHIP.sign(NONCE), NOW.plus(Duration.ofDays(3651))));
        assertEquals(CccdVerifier.Reason.UNTRUSTED_CSCA, failure.reason);
    }

    @Test
    void dataGroupsTheSodDidNotSignAreRefused() {
        TestChip other = TestChip.idCard(STATE, "001099009999");
        refused(CccdVerifier.Reason.HASH_MISMATCH, CHIP.sod, other.dg1, CHIP.dg15, CHIP.sign(NONCE));
        // a cloner's own key pair in DG15
        refused(CccdVerifier.Reason.HASH_MISMATCH, CHIP.sod, CHIP.dg1, other.dg15, other.sign(NONCE));
    }

    @Test
    void aSignatureThatIsNotTheChipsOverThisNonceIsRefused() {
        refused(CccdVerifier.Reason.BAD_AA, CHIP.sod, CHIP.dg1, CHIP.dg15, CHIP.sign(new byte[8]));
        refused(CccdVerifier.Reason.BAD_AA, CHIP.sod, CHIP.dg1, CHIP.dg15, TestChip.idCard(STATE, CCCD).sign(NONCE));
        refused(CccdVerifier.Reason.BAD_AA, CHIP.sod, CHIP.dg1, CHIP.dg15, flipped(CHIP.sign(NONCE), 1));
        refused(CccdVerifier.Reason.BAD_AA, CHIP.sod, CHIP.dg1, CHIP.dg15, new byte[256]);
        refused(CccdVerifier.Reason.BAD_AA, CHIP.sod, CHIP.dg1, CHIP.dg15, new byte[0]);
    }

    @Test
    void anEllipticCurveChipKeyIsRefused() throws Exception {
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(256);
        TestChip chip = TestChip.withChipKey(STATE, CCCD, ec.generateKeyPair().getPublic().getEncoded());
        refused(CccdVerifier.Reason.BAD_AA, chip.sod, chip.dg1, chip.dg15, chip.sign(NONCE));
    }

    /** The shipped trust anchor is the one the README names; anything else here would be accepted as the government. */
    @Test
    void theBundledTrustAnchorIsVietnamsCsca() throws Exception {
        List<X509Certificate> bundled = CscaCertificates.load("classpath:cccd/csca/*.pem");
        assertEquals(1, bundled.size());
        assertEquals("6f0a20d63a43fc589eaf0d8c52113a2a8bfa341c6f2fab04121238aa0c22b1a9",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bundled.get(0).getEncoded())));
        bundled.get(0).verify(bundled.get(0).getPublicKey(), new org.bouncycastle.jce.provider.BouncyCastleProvider());
    }
}
