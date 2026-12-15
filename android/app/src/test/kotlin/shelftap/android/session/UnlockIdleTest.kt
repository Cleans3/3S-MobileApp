package shelftap.android.session

import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.nfc.CardLink

/**
 * A member with the biometric lock goes to the background for longer than the idle limit and comes back. The app is locked,
 * asks for the biometric on its own (nobody touches the screen) and, once unlocked, the session is open again. The idle check
 * must not end that session on the next 15-second tick: unlocking is the member's activity.
 */
class UnlockIdleTest {
    private val limitMs = 300_000L
    private var now = 0L
    private val tracker = InactivityTracker(limitMs) { now }

    private fun lockedVault() = FakeVault(token = "rt1", lockEnabled = true, unlocked = false)

    @Test
    fun unlockingAfterALongAbsenceDoesNotLogTheMemberOutOnTheNextTick() = ApiHarness(lockedVault(), onSignedIn = tracker::touch).use { h ->
        runBlocking {
            h.session.restore()
            assertEquals(SessionState.Locked, h.session.state.value)
            now += 600_000 // ten minutes in the background, nobody touches the screen
            assertFalse(idleLogoutDue(tracker, h.session.state.value), "a locked app is not logged out for idleness")

            h.enqueueTokens("at2", "rt2")
            h.session.unlock { it } // the biometric prompt opens by itself and succeeds
            assertEquals(SessionState.Active, h.session.state.value)

            assertFalse(idleLogoutDue(tracker, h.session.state.value), "the next 15-second tick must not end the unlocked session")
        }
    }

    @Test
    fun aCancelledPromptIsNotActivity() = ApiHarness(lockedVault(), onSignedIn = tracker::touch).use { h ->
        runBlocking {
            h.session.restore()
            now += 600_000
            h.session.unlock { null }
            assertEquals(SessionState.Locked, h.session.state.value)
            assertTrue(tracker.expired(), "cancelling does not restart the timer")
        }
    }

    @Test
    fun aPasswordSignInIsActivity() = ApiHarness(onSignedIn = tracker::touch).use { h ->
        runBlocking {
            now += 600_000 // the login screen has been waiting for ten minutes
            assertTrue(tracker.expired())
            h.enqueueTokens("at1", "rt1")
            h.session.login("an@x.vn", "pw")
            assertEquals(SessionState.Active, h.session.state.value)
            assertFalse(idleLogoutDue(tracker, h.session.state.value))
        }
    }

    @Test
    fun aCardTapIsActivityEvenThoughNoTouchReachesTheScreen() = ApiHarness(onSignedIn = tracker::touch).use { h ->
        runBlocking {
            val link = CardLink { cmd ->
                when (cmd[1].toInt() and 0xFF) {
                    0xA4 -> byteArrayOf(0x90.toByte(), 0x00)
                    0x50 -> "0123456789ABCDEF".hexToByteArray() + byteArrayOf(1, 3, 4, 0, 0, 0x90.toByte(), 0x00)
                    0x60 -> ByteArray(128) { 0x11 } + byteArrayOf(0x90.toByte(), 0x00)
                    else -> byteArrayOf(0x6D, 0x00)
                }
            }
            now += 600_000
            assertTrue(tracker.expired())
            h.enqueue(200, """{"nonce":"${Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })}"}""")
            h.enqueueTokens("cat1", "crt1")
            h.session.cardLogin(link)
            assertEquals(SessionState.Active, h.session.state.value)
            assertFalse(idleLogoutDue(tracker, h.session.state.value))
        }
    }

    @Test
    fun aTokenRenewalIsNotActivity() = ApiHarness(FakeVault(token = "rt1"), onSignedIn = tracker::touch).use { h ->
        runBlocking {
            h.enqueueTokens("at1", "rt1")
            h.session.restore()
            now += 600_000
            h.enqueueProblem(401, "TOKEN_INVALID")
            h.enqueueTokens("at2", "rt2")
            h.enqueue(200, ApiHarness.ME_JSON)
            h.repo.me()
            assertTrue(tracker.expired(), "a background renewal must not keep an idle session alive")
        }
    }
}
