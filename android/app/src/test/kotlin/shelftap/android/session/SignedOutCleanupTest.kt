package shelftap.android.session

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SignedOutCleanupTest {
    private val states = MutableStateFlow<SessionState>(SessionState.Loading)
    private var cleanups = 0

    private fun bound(test: suspend kotlinx.coroutines.test.TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        SignedOutCleanup { cleanups++ }.bind(backgroundScope, states)
        test()
    }

    @Test fun aStartWithNoSessionCleansNothing() = bound {
        states.value = SessionState.LoggedOut()
        assertEquals(0, cleanups)
    }

    @Test fun aSessionFoundExpiredAtStartCleans() = bound {
        states.value = SessionState.LoggedOut(LogoutReason.INACTIVITY) // the last process signed in; the idle limit passed meanwhile
        assertEquals(1, cleanups)
    }

    @Test fun signingOutCleansOnce() = bound {
        states.value = SessionState.Active
        states.value = SessionState.LoggedOut()
        assertEquals(1, cleanups)
    }

    @Test fun everyWayASessionEndsCleans() = bound {
        for (reason in LogoutReason.entries) {
            states.value = SessionState.Active
            states.value = SessionState.LoggedOut(reason)
        }
        assertEquals(LogoutReason.entries.size, cleanups)
    }

    @Test fun aLockedSessionThatEndsCleans() = bound {
        states.value = SessionState.Locked
        states.value = SessionState.LoggedOut(LogoutReason.LOCK_KEY_INVALIDATED)
        assertEquals(1, cleanups)
    }

    @Test fun lockingAndUnlockingCleansNothing() = bound {
        states.value = SessionState.Active
        states.value = SessionState.Locked
        states.value = SessionState.Active
        assertEquals(0, cleanups)
    }
}
