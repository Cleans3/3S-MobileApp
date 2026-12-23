package shelftap.android.session

import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.nfc.CccdException
import shelftap.android.nfc.CccdFiles
import shelftap.android.nfc.CccdLink

class CccdLoginTest {
    private val nonce = ByteArray(8) { (it + 1).toByte() }
    private val files = CccdFiles(sod = byteArrayOf(0x77, 1, 2), dg1 = byteArrayOf(0x61, 3), dg15 = byteArrayOf(0x6F, 4))

    @Test
    fun readsTheChipThenSignsTheServersNonceAndSendsAllFour() = ApiHarness().use { h ->
        runBlocking {
            var signed: ByteArray? = null
            val chip = object : CccdLink {
                override fun readFiles() = files
                override fun sign(nonce: ByteArray): ByteArray = ByteArray(256) { 0x33 }.also { signed = nonce }
            }
            h.enqueue(200, """{"nonce":"${Base64.getEncoder().encodeToString(nonce)}"}""")
            h.enqueueTokens("cat1", "crt1")

            h.session.cccdLogin(chip)

            assertEquals("/api/auth/cccd/challenge", h.server.takeRequest().url.encodedPath)
            val auth = h.server.takeRequest()
            assertEquals("/api/auth/cccd", auth.url.encodedPath)
            assertEquals("ok", auth.headers["X-Device-Integrity"])
            val body = auth.body!!.utf8()
            val b64 = Base64.getEncoder()
            for ((field, bytes) in listOf("nonce" to nonce, "sod" to files.sod, "dg1" to files.dg1, "dg15" to files.dg15)) {
                assertTrue(body.contains(""""$field":"${b64.encodeToString(bytes)}""""), field)
            }
            assertTrue(body.contains(""""signature":"${b64.encodeToString(ByteArray(256) { 0x33 })}""""))
            assertTrue(body.contains(""""deviceId":"device-1""""))
            assertTrue(nonce.contentEquals(signed))
            assertEquals("crt1", h.vault.token)
            assertEquals(SessionState.Active, h.session.state.value)
        }
    }

    @Test
    fun aWrongCanNeverReachesTheServer() = ApiHarness().use { h ->
        runBlocking {
            val chip = object : CccdLink {
                override fun readFiles(): CccdFiles = throw CccdException.WrongCan(RuntimeException("63C2"))
                override fun sign(nonce: ByteArray): ByteArray = error("not reached")
            }
            try {
                h.session.cccdLogin(chip)
            } catch (_: CccdException.WrongCan) {
            }
            assertEquals(0, h.server.requestCount)
            assertNull(h.vault.token)
        }
    }
}
