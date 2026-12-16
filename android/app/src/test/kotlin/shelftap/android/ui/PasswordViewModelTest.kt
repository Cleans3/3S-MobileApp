package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.R
import shelftap.android.api.ApiHarness
import shelftap.android.session.SessionState

/** Changing the password with an email code: the two calls, the 10-day rule, the card-session step-up, and the forced first change. */
@OptIn(ExperimentalCoroutinesApi::class)
class PasswordViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun PasswordViewModel.await(what: (PasswordViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    private fun me(next: String? = null) =
        ApiHarness.ME_JSON.dropLast(1) + (if (next != null) ""","nextPasswordChangeAt":"$next"}""" else "}")

    @Test
    fun theAccountPageLearnsTheTenDayRuleFromMe(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me("2999-01-01T00:00:00Z"))
        val vm = PasswordViewModel(h.repo)
        val s = vm.await { it.email.isNotEmpty() }
        assertNotNull(s.blockedUntil)
        assertEquals("an@x.vn", s.email)
    }

    @Test
    fun aRulePassedOrAbsentBlocksNothing(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me("2020-01-01T00:00:00Z"))
        val s = PasswordViewModel(h.repo).await { it.email.isNotEmpty() }
        assertNull(s.blockedUntil)
    }

    @Test
    fun theForcedChangeDoesNotAskMeAndStillNeedsTheCode(): Unit = ApiHarness().use { h ->
        h.enqueueTokens("acc-1", "ref-1", mustChangePassword = true)
        runBlocking { h.session.login("an@x.vn", "issued-password") }
        assertEquals(SessionState.PasswordChangeRequired, h.session.state.value)
        h.server.takeRequest()

        h.enqueue(202, """{"resendAfter":60,"expiresIn":600}""")
        val vm = PasswordViewModel(h.repo, forced = true)
        vm.sendCode()
        vm.await { it.codeSent }
        val codeRequest = h.server.takeRequest()
        assertEquals("POST", codeRequest.method)
        assertEquals("/api/me/password/code", codeRequest.url.encodedPath)

        h.enqueue(204)
        vm.change("issued-password", "my own new phrase", "654321")
        vm.await { it.done }
        val change = h.server.takeRequest()
        assertEquals("/api/me/password", change.url.encodedPath)
        assertEquals("""{"currentPassword":"issued-password","newPassword":"my own new phrase","code":"654321"}""", change.body!!.utf8())
        assertEquals(SessionState.Active, h.session.state.value) // the gate lifts
        assertEquals(3, h.server.requestCount) // login, code, change
    }

    @Test
    fun sendingTheCodeStartsTheCountdown(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me())
        h.enqueue(202, """{"resendAfter":60,"expiresIn":600}""")
        val vm = PasswordViewModel(h.repo)
        vm.await { it.email.isNotEmpty() }
        vm.sendCode()
        val s = vm.await { it.codeSent }
        assertEquals(60, s.resendIn)
        assertNull(s.error)
    }

    @Test
    fun aWrongCodeAndAnExpiredCodeAreToldApart(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me())
        val vm = PasswordViewModel(h.repo)
        vm.await { it.email.isNotEmpty() }
        h.enqueue(400, """{"code":"CODE_INVALID","attemptsLeft":2}""")
        vm.change("old-password", "new-password", "111111")
        assertEquals(uiText(R.string.err_code_invalid_left, 2), vm.await { !it.busy && it.error != null }.error)
        h.enqueue(400, """{"code":"CODE_EXPIRED"}""")
        vm.change("old-password", "new-password", "111111")
        val s = vm.await { !it.busy && it.error == uiText(R.string.err_code_expired) }
        assertEquals(0, s.resendIn)
    }

    @Test
    fun aWrongCurrentPasswordIsShownAsSuch(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me())
        val vm = PasswordViewModel(h.repo)
        vm.await { it.email.isNotEmpty() }
        h.enqueueProblem(401, "INVALID_CREDENTIALS")
        vm.change("wrong", "new-password", "123456")
        assertEquals(uiText(R.string.err_invalid_credentials), vm.await { !it.busy && it.error != null }.error)
    }

    @Test
    fun theServersTooSoonAnswerClosesThePageUntilTheDate(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me())
        val vm = PasswordViewModel(h.repo)
        vm.await { it.email.isNotEmpty() }
        h.enqueue(409, """{"code":"PASSWORD_CHANGE_TOO_SOON","nextAllowedAt":"2999-01-01T00:00:00Z"}""")
        vm.sendCode()
        val s = vm.await { it.blockedUntil != null }
        assertNull(s.error)
        assertFalse(s.codeSent)
    }

    @Test
    fun aCardSessionIsAskedForThePasswordThenTheCodeIsSent(): Unit = ApiHarness().use { h ->
        h.enqueue(200, me())
        val vm = PasswordViewModel(h.repo)
        vm.await { it.email.isNotEmpty() }
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.sendCode()
        val s = vm.await { it.stepUp }
        assertNull(s.error)
        assertFalse(s.codeSent)

        h.enqueue(202, """{"resendAfter":60,"expiresIn":600}""")
        vm.stepUpDone()
        vm.await { it.codeSent }
        assertFalse(vm.state.value.stepUp)
        assertTrue(h.server.requestCount >= 3)
    }
}
