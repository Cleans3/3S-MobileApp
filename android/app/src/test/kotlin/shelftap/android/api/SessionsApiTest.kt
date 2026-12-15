package shelftap.android.api

import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.nfc.CardLink
import shelftap.android.session.FakeVault

/** The session list and the device name against API.md: paths, verbs, bodies and the step-up answer. */
class SessionsApiTest {
    private val listJson = """[
        {"sessionId":"s-new","deviceName":"Pixel 7","method":"PWD","createdAt":"2026-12-01T01:00:00Z","lastUsedAt":"2026-12-01T09:00:00Z","current":true},
        {"sessionId":"s-old","deviceName":null,"method":"CARD","createdAt":"2026-11-01T01:00:00Z","lastUsedAt":"2026-11-02T09:00:00Z","current":false}]"""

    @Test
    fun loginSendsTheDeviceNameOnlyWhenThereIsOne() {
        ApiHarness(deviceName = { "Pixel 7" }).use { h ->
            runBlocking {
                h.enqueueTokens("at", "rt")
                h.session.login("an@x.vn", "pw")
                assertTrue(h.server.takeRequest().body!!.utf8().contains(""""deviceName":"Pixel 7""""))
            }
        }
        ApiHarness().use { h ->
            runBlocking {
                h.enqueueTokens("at", "rt")
                h.session.login("an@x.vn", "pw")
                assertFalse(h.server.takeRequest().body!!.utf8().contains("deviceName"))
            }
        }
    }

    @Test
    fun cardLoginSendsTheDeviceNameToo() = ApiHarness(deviceName = { "Galaxy A14" }).use { h ->
        runBlocking {
            val link = CardLink { cmd ->
                when (cmd[1].toInt() and 0xFF) {
                    0xA4 -> byteArrayOf(0x90.toByte(), 0x00)
                    0x50 -> "0123456789ABCDEF".hexToByteArray() + byteArrayOf(1, 3, 4, 0, 0, 0x90.toByte(), 0x00)
                    0x60 -> ByteArray(128) { 0x11 } + byteArrayOf(0x90.toByte(), 0x00)
                    else -> byteArrayOf(0x6D, 0x00)
                }
            }
            h.enqueue(200, """{"nonce":"${Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })}"}""")
            h.enqueueTokens("cat", "crt")
            h.session.cardLogin(link)
            h.server.takeRequest() // challenge
            assertTrue(h.server.takeRequest().body!!.utf8().contains(""""deviceName":"Galaxy A14""""))
        }
    }

    @Test
    fun theListIsReadFromGetMeSessions() = ApiHarness(FakeVault(token = "rt")).use { h ->
        runBlocking {
            h.enqueueTokens("at", "rt2")
            h.session.restore()
            h.server.takeRequest()
            h.enqueue(200, listJson)
            val list = h.repo.sessions()
            val request = h.server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/me/sessions", request.url.encodedPath)
            assertEquals(2, list.size)
            assertTrue(list[0].current)
            assertEquals("Pixel 7", list[0].deviceName)
            assertNull(list[1].deviceName)
            assertEquals("CARD", list[1].method)
        }
    }

    @Test
    fun endingOneSessionIsADeleteOnItsId() = ApiHarness().use { h ->
        runBlocking {
            h.enqueue(204)
            h.repo.endSession("s-old")
            val request = h.server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/me/sessions/s-old", request.url.encodedPath)
        }
    }

    @Test
    fun endingTheOthersIsADeleteOnTheCollection() = ApiHarness().use { h ->
        runBlocking {
            h.enqueue(204)
            h.repo.endOtherSessions()
            val request = h.server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/me/sessions", request.url.encodedPath)
        }
    }

    @Test
    fun aCardSessionGetsTheStepUpCodeWhenItTriesToEndOne() = ApiHarness().use { h ->
        runBlocking {
            h.enqueueProblem(403, "STEP_UP_REQUIRED")
            val e = runCatching { h.repo.endSession("s-old") }.exceptionOrNull() as ApiException.Http
            assertEquals(ErrorCode.STEP_UP_REQUIRED, e.code)
        }
    }
}
