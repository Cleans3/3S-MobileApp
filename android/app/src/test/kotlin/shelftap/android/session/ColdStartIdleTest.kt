package shelftap.android.session

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.api.ApiHarness

/**
 * Behind section 3.1 of security/standards-check.md. The idle timer lives in the process (AppContainer), and
 * ShelfTapApp.onCreate calls session.restore(). These tests pin down what that means today: a new process has a new
 * idle timer and restores the session from the stored refresh token with no prompt, however long the app was idle.
 * They describe current behaviour and pass. When the idle time is persisted and checked on restore, they must change.
 */
class ColdStartIdleTest {
    private val limitMs = 300_000L

    @Test
    fun aNewProcessStartsWithAFreshIdleTimerNoMatterHowLongTheAppWasIdle() {
        var now = 0L
        val oldProcess = InactivityTracker(limitMs) { now }
        now += 3_600_000 // one hour with no touch
        assertTrue(oldProcess.expired(), "the old process would have logged out")

        val newProcess = InactivityTracker(limitMs) { now } // what AppContainer builds after the process is killed
        assertFalse(newProcess.expired(), "a new process forgets the idle time")
        assertEquals(limitMs, newProcess.remainingMs())
    }

    @Test
    fun restoreOnColdStartOpensTheSessionWithoutAnyIdleCheckOrPrompt() = ApiHarness(
        shelftap.android.session.FakeVault(token = "rt-from-an-hour-ago"),
    ).use { h ->
        runBlocking {
            h.enqueueTokens("at-new", "rt-new")
            h.session.restore() // what ShelfTapApp.onCreate does
            assertEquals(SessionState.Active, h.session.state.value)
            assertEquals("rt-new", h.vault.token)
            assertEquals(1, h.server.requestCount, "one refresh call, no prompt, no password")
        }
    }
}
