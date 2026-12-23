package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import shelftap.android.ui.RegisterViewModel.Step
import shelftap.android.session.SessionState

/** The three-step registration: what each step sends, what each failure does to the screen, and that cancelling keeps nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
class RegisterViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val viewModels = TestViewModels()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))

    @After
    fun tearDown() {
        viewModels.clearAndJoin()
        Dispatchers.resetMain()
    }

    private fun newVm(h: ApiHarness) = viewModels.track(RegisterViewModel(h.session))

    private fun RegisterViewModel.await(what: (RegisterViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    private val codeSent = """{"resendAfter":60,"expiresIn":600}"""
    private val token = """{"registrationToken":"reg-token-1","expiresIn":900}"""

    @Test
    fun theEmailStepSendsTheEmailAndStartsTheResendCountdown(): Unit = ApiHarness().use { h ->
        h.enqueue(202, codeSent)
        val vm = newVm(h)
        vm.sendCode("  an@x.vn ")
        val s = vm.await { it.step == Step.CODE && !it.busy }
        assertEquals("an@x.vn", s.email)
        assertEquals(60, s.resendIn)
        val request = h.server.takeRequest()
        assertEquals("/api/register/email", request.url.encodedPath)
        assertEquals("""{"email":"an@x.vn"}""", request.body!!.utf8())

        scheduler.advanceTimeBy(61_000)
        scheduler.runCurrent()
        assertEquals(0, vm.state.value.resendIn)
        viewModels.clearAndJoin()
    }

    @Test
    fun aBadEmailIsRefusedBeforeAnyCall(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        vm.sendCode("not-an-email")
        assertEquals(uiText(R.string.err_validation), vm.state.value.error)
        assertEquals(0, h.server.requestCount)
        viewModels.clearAndJoin()
    }

    @Test
    fun aWrongCodeSaysHowManyTriesAreLeftAndStaysOnTheStep(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent)
        vm.sendCode("an@x.vn")
        vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(400, """{"code":"CODE_INVALID","attemptsLeft":4}""")
        vm.verify("000000")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.CODE, s.step)
        assertEquals(uiText(R.string.err_code_invalid_left, 4), s.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun anExpiredCodeOpensSendAgain(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent)
        vm.sendCode("an@x.vn")
        vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(400, """{"code":"CODE_EXPIRED"}""")
        vm.verify("123456")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.CODE, s.step)
        assertEquals(0, s.resendIn)
        assertEquals(uiText(R.string.err_code_expired), s.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun aTooShortCodeIsNotSent(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent)
        vm.sendCode("an@x.vn")
        vm.await { it.step == Step.CODE && !it.busy }
        vm.verify("123")
        assertEquals(1, h.server.requestCount)
        assertEquals(uiText(R.string.err_validation), vm.state.value.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun completingSendsTheTokenAndSignsInLikeAPasswordLogin(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent)
        vm.sendCode("an@x.vn")
        vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(200, token)
        vm.verify("123456")
        vm.await { it.step == Step.PASSWORD && !it.busy }
        val verify = h.server.takeRequest().let { h.server.takeRequest() }
        assertEquals("/api/register/verify", verify.url.encodedPath)
        assertEquals("""{"email":"an@x.vn","code":"123456"}""", verify.body!!.utf8())

        h.enqueue(201, ApiHarness.tokenPair("acc-1", "ref-1"))
        vm.complete(" An Nguyen ", "correct horse battery", "correct horse battery")
        runBlocking { withTimeout(5_000) { h.session.state.first { it == SessionState.Active } } }
        vm.await { !it.busy }
        val complete = h.server.takeRequest()
        assertEquals("/api/register/complete", complete.url.encodedPath)
        val body = complete.body!!.utf8()
        assertTrue(body.contains(""""registrationToken":"reg-token-1""""), body)
        assertTrue(body.contains(""""fullName":"An Nguyen""""), body)
        assertTrue(body.contains(""""deviceId":"device-1""""), body)
        assertEquals("ref-1", h.vault.token) // the refresh token is stored as after a login
        viewModels.clearAndJoin()
    }

    @Test
    fun aTooWeakPasswordKeepsTheTokenSoTheMemberCanTryAgain(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent); vm.sendCode("an@x.vn"); vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(200, token); vm.verify("123456"); vm.await { it.step == Step.PASSWORD && !it.busy }
        h.enqueue(400, """{"code":"PASSWORD_TOO_WEAK"}""")
        vm.complete("An", "password1234", "password1234")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.PASSWORD, s.step)
        assertEquals(uiText(R.string.err_password_weak), s.error)
        h.enqueue(201, ApiHarness.tokenPair("acc-1", "ref-1"))
        vm.complete("An", "a much better phrase", "a much better phrase")
        runBlocking { withTimeout(5_000) { h.session.state.first { it == SessionState.Active } } }
        vm.await { !it.busy }
        viewModels.clearAndJoin()
    }

    @Test
    fun anExpiredRegistrationStartsOver(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent); vm.sendCode("an@x.vn"); vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(200, token); vm.verify("123456"); vm.await { it.step == Step.PASSWORD && !it.busy }
        h.enqueue(400, """{"code":"REGISTRATION_EXPIRED"}""")
        vm.complete("An", "correct horse battery", "correct horse battery")
        val s = vm.await { it.step == Step.EMAIL && it.error != null && !it.busy }
        assertEquals(uiText(R.string.err_registration_expired), s.error)
        // The token is gone: completing again does not even call the server.
        val before = h.server.requestCount
        vm.complete("An", "correct horse battery", "correct horse battery")
        assertEquals(before, h.server.requestCount)
        viewModels.clearAndJoin()
    }

    @Test
    fun anEmailThatBecameAMemberSendsTheMemberToTheLogin(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent); vm.sendCode("an@x.vn"); vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(200, token); vm.verify("123456"); vm.await { it.step == Step.PASSWORD && !it.busy }
        h.enqueue(409, """{"code":"CONFLICT"}""")
        vm.complete("An", "correct horse battery", "correct horse battery")
        val s = vm.await { it.emailTaken && !it.busy }
        assertEquals(uiText(R.string.err_register_email_taken), s.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun aRateLimitShowsTheWaitAndKeepsTheStep(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent); vm.sendCode("an@x.vn"); vm.await { it.step == Step.CODE && !it.busy }
        h.enqueueProblem(429, "RATE_LIMITED", "Retry-After" to "45")
        vm.sendCode("an@x.vn")
        val s = vm.await { !it.busy && it.error != null }
        assertEquals(Step.CODE, s.step)
        assertEquals(45, s.resendIn)
        assertEquals(uiText(R.string.err_rate_limited_retry, 45L), s.error)
        viewModels.clearAndJoin()
    }

    @Test
    fun cancellingDiscardsEverythingIncludingTheToken(): Unit = ApiHarness().use { h ->
        val vm = newVm(h)
        h.enqueue(202, codeSent); vm.sendCode("an@x.vn"); vm.await { it.step == Step.CODE && !it.busy }
        h.enqueue(200, token); vm.verify("123456"); vm.await { it.step == Step.PASSWORD && !it.busy }
        vm.reset()
        assertEquals(RegisterViewModel.UiState(), vm.state.value)
        val before = h.server.requestCount
        vm.complete("An", "correct horse battery", "correct horse battery")
        assertEquals(before, h.server.requestCount) // nothing to send: no account is made
        assertFalse(vm.state.value.busy)
        viewModels.clearAndJoin()
    }
}
