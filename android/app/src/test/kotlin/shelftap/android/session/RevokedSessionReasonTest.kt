package shelftap.android.session

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test
import shelftap.android.api.ApiHarness

/**
 * Seen on the emulator: another device ended this device's session, the Loans screen sent several requests at once, and the member
 * landed on the welcome screen with no word about why. The first request wiped the session with SESSION_EXPIRED, the next found the
 * vault empty and wiped again with no reason, which replaced the first. The reason has to survive the queued requests.
 */
class RevokedSessionReasonTest {
    @Test
    fun aSecondRequestAfterTheSessionEndedDoesNotEraseTheReason() = ApiHarness(FakeVault(token = "rt")).use { h ->
        runBlocking {
            h.enqueueProblem(401, "TOKEN_INVALID") // the refresh of the first request: the session was ended elsewhere
            h.session.refreshAfterUnauthorized("old-access-1")
            assertEquals(SessionState.LoggedOut(LogoutReason.SESSION_EXPIRED), h.session.state.value)
            assertNull(h.vault.token)

            h.session.refreshAfterUnauthorized("old-access-2") // the queued request finds the vault empty
            assertEquals(SessionState.LoggedOut(LogoutReason.SESSION_EXPIRED), h.session.state.value, "the member is still told why")
            assertEquals(1, h.server.requestCount, "and nothing more is sent")
        }
    }

    @Test
    fun anEmptyVaultWhileSignedInStillEndsTheSession() = ApiHarness(FakeVault(token = null)).use { h ->
        runBlocking {
            h.session.refreshAfterUnauthorized("x")
            assertEquals(SessionState.LoggedOut(null), h.session.state.value)
        }
    }
}
