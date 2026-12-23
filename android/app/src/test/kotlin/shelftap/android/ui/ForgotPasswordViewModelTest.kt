package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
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
import shelftap.android.ui.ForgotPasswordViewModel.Step

/** Forgot password: email, then code plus new password. No session is made; the login follows. */
@OptIn(ExperimentalCoroutinesApi::class)
class ForgotPasswordViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val viewModels = TestViewModels()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))

    @After
    fun tearDown() {
        viewModels.clearAndJoin()
        Dispatchers.resetMain()
    }

    private fun newVm(h: ApiHarness) = viewModels.track(ForgotPasswordViewModel(h.session))

    private fun ForgotPasswordViewModel.await(what: (ForgotPasswordViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    private val codeSent = """{"resendAfter":60,"expiresIn":600}"""

    private fun ApiHarness.toResetStep(vm: ForgotPasswordViewModel) {
        enqueue(202, codeSent)
        vm.sendCode("an@x.vn")
        vm.await { it.step == Step.RESET && !it.busy }
    }

    @Test
    fun theEmailStepAsksForACodeAndStartsTheCountdown(): Unit = ApiHarness().use { h ->
        h.enqueue(202, codeSent)
        val vm = newVm(h)
        vm.sendCode("  an@x.vn ")
        val s = vm.await { it.step == Step.RESET && !it.busy }
        assertEquals("an@x.vn", s.email)
        assertEquals(60, s.resendIn)
        val request = h.server.takeRequest()
        assertEquals("/api/recovery/forgot", request.url.encodedPath)
        assertEquals("""{"email":"an@x.vn"}""", request.body!!.utf8())
        viewModels.clearAndJoin()
    }

    @Test
    fun aBadEmailIsRefusedBeforeAnyCall(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        vm.sendCode("nope")
        assertEquals(uiText(R.string.err_validation), vm.state.value.error)
        assertEquals(0, h.server.requestCount)
        viewModels.clearAndJoin()
    }

    @Test
    fun resettingSendsEmailCodeAndPasswordThenFinishesWithoutASession(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        h.server.takeRequest()
        h.enqueue(204)
        vm.resetPassword("123 456", "a much better phrase", "a much better phrase")
        val s = vm.await { it.done && !it.busy }
        assertEquals("an@x.vn", s.email)
        val request = h.server.takeRequest()
        assertEquals("/api/recovery/forgot/complete", request.url.encodedPath)
        assertEquals("""{"email":"an@x.vn","code":"123456","newPassword":"a much better phrase"}""", request.body!!.utf8())
        assertNull(h.vault.token) // nothing is signed in or stored
        assertEquals(SessionState.Loading, h.session.state.value)
        viewModels.clearAndJoin()
    }

    @Test
    fun aWrongCodeShowsTriesLeftAndKeepsTheStep(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        h.enqueue(400, """{"code":"CODE_INVALID","attemptsLeft":3}""")
        vm.resetPassword("000000", "a much better phrase", "a much better phrase")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.RESET, s.step)
        assertEquals(uiText(R.string.err_code_invalid_left, 3), s.error)
        assertFalse(s.done)
        viewModels.clearAndJoin()
    }

    @Test
    fun aBurnedOrExpiredCodeOpensSendAgain(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        h.server.takeRequest()
        h.enqueue(400, """{"code":"CODE_INVALID","attemptsLeft":0}""")
        vm.resetPassword("000000", "a much better phrase", "a much better phrase")
        val burned = vm.await { !it.busy && it.error != null }
        assertEquals(0, burned.resendIn)
        assertEquals(uiText(R.string.err_code_expired), burned.error)
        h.server.takeRequest()

        h.enqueue(400, """{"code":"CODE_EXPIRED"}""")
        vm.resetPassword("000000", "a much better phrase", "a much better phrase")
        h.server.takeRequest()
        assertEquals(uiText(R.string.err_code_expired), vm.await { !it.busy && it.error == uiText(R.string.err_code_expired) }.error)
        assertEquals(0, vm.state.value.resendIn)
        viewModels.clearAndJoin()
    }

    @Test
    fun aTooWeakPasswordKeepsTheStepAndTheCodeUsable(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        h.enqueue(400, """{"code":"PASSWORD_TOO_WEAK"}""")
        vm.resetPassword("123456", "password1234", "password1234")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.RESET, s.step)
        assertEquals(uiText(R.string.err_password_weak), s.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun theFormIsCheckedBeforeSending(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        val before = h.server.requestCount
        vm.resetPassword("123", "a much better phrase", "a much better phrase") // short code
        vm.resetPassword("123456", "short", "short")
        vm.resetPassword("123456", "a much better phrase", "a much better phras")
        assertEquals(before, h.server.requestCount)
        assertTrue(vm.state.value.error != null)
        viewModels.clearAndJoin()
    }

    @Test
    fun aRateLimitOnSendAgainShowsTheWait(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        h.enqueueProblem(429, "RATE_LIMITED", "Retry-After" to "40")
        vm.sendCode("an@x.vn")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.RESET, s.step)
        assertEquals(40, s.resendIn)
        viewModels.clearAndJoin()
    }

    @Test
    fun cancellingDiscardsEverything(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.toResetStep(vm)
        vm.cancel()
        assertEquals(ForgotPasswordViewModel.UiState(), vm.state.value)
        viewModels.clearAndJoin()
    }
}
