package shelftap.android.probe

import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.engines.RSAEngine
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.signers.ISO9796d2Signer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey

class CccdProbeTest {
    @Test
    fun unwrapsShortAndLongFormTag77() {
        val body = ByteArray(300) { it.toByte() }
        assertArrayEquals(body.copyOf(5), CccdProbe.unwrapTag77(byteArrayOf(0x77, 5) + body.copyOf(5)))
        assertArrayEquals(body, CccdProbe.unwrapTag77(byteArrayOf(0x77, 0x82.toByte(), 0x01, 0x2C) + body))
    }

    /** Signs like an ICAO chip: RSA-2048, ISO 9796-2 scheme 1, SHA-1, implicit trailer, M1 fills the block, M2 = challenge. */
    @Test
    fun verifiesAChipStyleRsaActiveAuthenticationAndRejectsAnotherChallenge() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = pair.public as RSAPublicKey
        val priv = pair.private as RSAPrivateKey
        val challenge = ByteArray(8) { (it + 1).toByte() }
        val chip = ISO9796d2Signer(RSAEngine(), SHA1Digest(), true)
        chip.init(true, RSAKeyParameters(true, priv.modulus, priv.privateExponent))
        val m1 = ByteArray(234) { 0x5A }
        chip.update(m1 + challenge, 0, m1.size + challenge.size)
        val response = chip.generateSignature()

        assertTrue(CccdProbe.verifyRsaAA(pub, challenge, response))
        assertFalse(CccdProbe.verifyRsaAA(pub, ByteArray(8), response))
    }
}
