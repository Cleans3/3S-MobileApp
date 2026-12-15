package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.api.Fine

/** Fine payment from wallet balance: confirmation carries live balance and refreshes wallet + fines after paying. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoansPayFineTest {
    private val loansJson = """[{"loanId":"l1","copyId":"c1","titleId":"t1","title":"Số đỏ","barcode":"BC01","outAt":"2026-11-01T00:00:00Z","dueAt":"2026-11-15T00:00:00Z","returnedAt":null,"renewals":0,"renewable":false}]"""
    private val unpaidFinesJson = """[{"fineId":"f1","loanId":"l1","amountVnd":15000,"paidAt":null}]"""
    private val paidFinesJson = """[{"fineId":"f1","loanId":"l1","amountVnd":15000,"paidAt":"2026-12-15T10:00:00Z"}]"""
    private val walletBeforeJson = """{"balanceVnd":50000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""
    private val walletAfterJson = """{"balanceVnd":35000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun jsonResponse(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun confirmPayFineRefreshesFinesAndWallet(): Unit = ApiHarness().use { h ->
        var paid = false
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/me/loans" -> jsonResponse(200, loansJson)
                "/api/me/fines" -> jsonResponse(200, if (paid) paidFinesJson else unpaidFinesJson)
                "/api/me/wallet" -> jsonResponse(200, if (paid) walletAfterJson else walletBeforeJson)
                "/api/me/fines/f1/pay-from-balance" -> {
                    paid = true
                    jsonResponse(200, """{"fineId":"f1","loanId":"l1","amountVnd":15000,"paidAt":"2026-12-15T10:00:00Z"}""")
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val vm = LoansViewModel(h.repo)
        runBlocking {
            withTimeout(5_000) {
                vm.state.first { it.list is Load.Ready }
                vm.fines.first { it != null }
                vm.wallet.first { it != null }
            }
        }

        vm.requestPayFine(Fine("f1", "l1", 15_000L, null), "Số đỏ")
        val pending = runBlocking { withTimeout(5_000) { vm.pendingFine.first { it != null } } }
        assertNotNull(pending)
        assertEquals(50_000L, pending.balanceVnd)

        vm.confirmPayFine()
        runBlocking {
            withTimeout(5_000) {
                vm.paidAmount.first { it == 15_000L }
                vm.wallet.first { it?.balanceVnd == 35_000L }
                vm.fines.first { it?.single()?.paidAt != null }
            }
        }
        assertNull(vm.pendingFine.value)
        assertEquals(35_000L, vm.wallet.value?.balanceVnd)
    }

    @Test
    fun insufficientBalanceFromServerSurfacesError(): Unit = ApiHarness().use { h ->
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/me/loans" -> jsonResponse(200, loansJson)
                "/api/me/fines" -> jsonResponse(200, unpaidFinesJson)
                "/api/me/wallet" -> jsonResponse(200, walletBeforeJson)
                "/api/me/fines/f1/pay-from-balance" -> jsonResponse(
                    409,
                    """{"type":"about:blank","title":"Conflict","status":409,"detail":"insufficient","code":"INSUFFICIENT_BALANCE"}""",
                )
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val vm = LoansViewModel(h.repo)
        runBlocking {
            withTimeout(5_000) {
                vm.state.first { it.list is Load.Ready }
                vm.fines.first { it != null }
                vm.wallet.first { it != null }
            }
        }

        vm.requestPayFine(Fine("f1", "l1", 15_000L, null), "Số đỏ")
        runBlocking { withTimeout(5_000) { vm.pendingFine.first { it != null } } }

        vm.confirmPayFine()
        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.error != null } } }
        assertNotNull(state.error)
    }

    private fun stepUpHarness(h: ApiHarness, payAnswers: ArrayDeque<MockResponse>, payRequests: MutableList<String>) {
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/me/loans" -> jsonResponse(200, loansJson)
                "/api/me/fines" -> jsonResponse(200, unpaidFinesJson)
                "/api/me/wallet" -> jsonResponse(200, walletBeforeJson)
                "/api/me/fines/f1/pay-from-balance" -> { payRequests += request.url.encodedPath; payAnswers.removeFirst() }
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }

    private fun LoansViewModel.openPayment() {
        runBlocking { withTimeout(5_000) { state.first { it.list is Load.Ready }; fines.first { it != null }; wallet.first { it != null } } }
        requestPayFine(Fine("f1", "l1", 15_000L, null), "Số đỏ")
        runBlocking { withTimeout(5_000) { pendingFine.first { it != null } } }
    }

    @Test
    fun aCardSessionIsAskedForThePasswordAndThePaymentRunsOnceAfterIt(): Unit = ApiHarness().use { h ->
        val payRequests = mutableListOf<String>()
        stepUpHarness(h, ArrayDeque(listOf(
            jsonResponse(403, """{"type":"about:blank","title":"Forbidden","status":403,"detail":"step-up","code":"STEP_UP_REQUIRED"}"""),
            jsonResponse(200, """{"fineId":"f1","loanId":"l1","amountVnd":15000,"paidAt":"2026-12-15T10:00:00Z"}"""),
        )), payRequests)
        val vm = LoansViewModel(h.repo)
        vm.openPayment()

        vm.confirmPayFine()
        runBlocking { withTimeout(5_000) { vm.needsPassword.first { it } } }
        assertEquals(1, payRequests.size)
        assertNull(vm.state.value.error)

        vm.stepUpDone()
        runBlocking { withTimeout(5_000) { vm.paidAmount.first { it == 15_000L } } }
        assertEquals(2, payRequests.size)
        assertEquals(false, vm.needsPassword.value)
    }

    @Test
    fun aSecondStepUpAnswerAfterThePasswordShowsTheErrorInsteadOfLooping(): Unit = ApiHarness().use { h ->
        val payRequests = mutableListOf<String>()
        stepUpHarness(h, ArrayDeque(listOf(jsonResponse(403, """{"type":"about:blank","title":"Forbidden","status":403,"detail":"step-up","code":"STEP_UP_REQUIRED"}"""), jsonResponse(403, """{"type":"about:blank","title":"Forbidden","status":403,"detail":"step-up","code":"STEP_UP_REQUIRED"}"""))), payRequests)
        val vm = LoansViewModel(h.repo)
        vm.openPayment()

        vm.confirmPayFine()
        runBlocking { withTimeout(5_000) { vm.needsPassword.first { it } } }
        vm.stepUpDone()
        runBlocking { withTimeout(5_000) { vm.state.first { it.error != null } } }
        assertEquals(2, payRequests.size)
        assertEquals(false, vm.needsPassword.value)
    }

    @Test
    fun cancellingThePasswordDialogDoesNotPayAndLeavesNoError(): Unit = ApiHarness().use { h ->
        val payRequests = mutableListOf<String>()
        stepUpHarness(h, ArrayDeque(listOf(jsonResponse(403, """{"type":"about:blank","title":"Forbidden","status":403,"detail":"step-up","code":"STEP_UP_REQUIRED"}"""))), payRequests)
        val vm = LoansViewModel(h.repo)
        vm.openPayment()

        vm.confirmPayFine()
        runBlocking { withTimeout(5_000) { vm.needsPassword.first { it } } }
        vm.stepUpDismissed()
        vm.stepUpDone() // nothing is left to run
        assertEquals(1, payRequests.size)
        assertEquals(false, vm.needsPassword.value)
        assertNull(vm.state.value.error)
    }
}
