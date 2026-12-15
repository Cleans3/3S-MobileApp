package shelftap.android.session

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.api.ApiHarness

/**
 * Section 3.1 of security/standards-check.md. The idle timer lives in the process and the system (or the member) can end
 * the process, so a restart used to hand out a fresh timer and a session without a prompt. These tests pin the fix: the idle
 * time is restored from the store, and restore(idleExpired = true) ends an open session instead of renewing it.
 * What they do not cover: ShelfTapApp and MainActivity themselves (they need a device).
 */
class ColdStartIdleTest {
    private val limitMs = 300_000L

    @Test
    fun aNewProcessLearnsHowLongTheAppWasIdle() {
        var now = 0L
        val tracker = InactivityTracker(limitMs) { now }
        assertFalse(tracker.expired(), "a new process starts as if the member had just touched the screen")

        tracker.restoreIdle(3_600_000) // what ShelfTapApp does with ActivityStore.idleMs()
        assertTrue(tracker.expired())

        tracker.restoreIdle(60_000)
        assertFalse(tracker.expired())
        assertEquals(240_000, tracker.remainingMs(), "the minute already spent counts")
        now += 240_000
        assertTrue(tracker.expired())
        assertEquals(300_000, tracker.idleMs())
    }

    @Test
    fun restoreAfterTheIdleLimitEndsTheSessionInsteadOfRenewingIt() = ApiHarness(FakeVault(token = "rt-from-an-hour-ago")).use { h ->
        runBlocking {
            h.enqueue(204) // the server-side revoke
            h.session.restore(idleExpired = true)

            assertEquals(SessionState.LoggedOut(LogoutReason.INACTIVITY), h.session.state.value)
            assertNull(h.vault.token, "the stored token is gone")
            assertNull(h.session.accessToken())
            assertEquals(1, h.server.requestCount)
            val request = h.server.takeRequest()
            assertEquals("/api/auth/logout", request.url.encodedPath, "only a revoke is sent, never a refresh")
            assertTrue(request.body!!.utf8().contains("rt-from-an-hour-ago"))
        }
    }

    @Test
    fun theLocalWipeDoesNotWaitForTheNetwork() = ApiHarness(FakeVault(token = "rt")).use { h ->
        runBlocking {
            h.enqueueProblem(500, "UNKNOWN")
            h.session.restore(idleExpired = true)
            assertEquals(SessionState.LoggedOut(LogoutReason.INACTIVITY), h.session.state.value)
            assertNull(h.vault.token, "an unreachable server does not keep the session alive")
        }
    }

    @Test
    fun restoreWithinTheLimitStillRenewsTheSession() = ApiHarness(FakeVault(token = "rt")).use { h ->
        runBlocking {
            h.enqueueTokens("at", "rt2")
            h.session.restore(idleExpired = false)
            assertEquals(SessionState.Active, h.session.state.value)
            assertEquals("/api/auth/refresh", h.server.takeRequest().url.encodedPath)
        }
    }

    @Test
    fun aBiometricLockedVaultStaysLockedWhateverTheIdleTime() = ApiHarness(FakeVault(token = "rt", lockEnabled = true, unlocked = false)).use { h ->
        runBlocking {
            h.session.restore(idleExpired = true)
            assertEquals(SessionState.Locked, h.session.state.value, "the biometric is the prompt")
            assertEquals("rt", h.vault.token)
            assertEquals(0, h.server.requestCount)
        }
    }

    @Test
    fun anEmptyVaultIsJustLoggedOut() = ApiHarness().use { h ->
        runBlocking {
            h.session.restore(idleExpired = true)
            assertEquals(SessionState.LoggedOut(null), h.session.state.value)
        }
    }
}
