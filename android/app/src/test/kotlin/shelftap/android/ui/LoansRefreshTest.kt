package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertTrue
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

/**
 * The drawer saves and restores the Loans destination, so its view model lives on while the member is on Catalog. Entering
 * the screen again has to read the loans again: a loan made at a desk or the kiosk in the meantime must show (F-44).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoansRefreshTest {
    private val oneLoan = """[{"loanId":"l1","copyId":"c1","titleId":"t1","title":"Số đỏ","barcode":"BC01","outAt":"2026-12-10T00:00:00Z","dueAt":"2026-12-24T00:00:00Z","returnedAt":null,"renewals":0,"renewable":true}]"""
    private val walletJson = """{"balanceVnd":50000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun enteringTheScreenAgainShowsALoanMadeElsewhere(): Unit = ApiHarness().use { h ->
        var loans = "[]"
        var loanReads = 0
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/me/loans" -> { loanReads++; json(200, loans) }
                "/api/me/fines" -> json(200, "[]")
                "/api/me/wallet" -> json(200, walletJson)
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val vm = LoansViewModel(h.repo)
        runBlocking { withTimeout(5_000) { vm.state.first { it.list is Load.Ready } } }
        assertEquals(emptyList(), (vm.state.value.list as Load.Ready).value)
        assertEquals(1, loanReads)

        loans = oneLoan // borrowed at the kiosk while the member looked at the catalog
        vm.refresh()
        val ready = runBlocking { withTimeout(5_000) { vm.state.first { (it.list as? Load.Ready)?.value?.size == 1 } } }
        assertEquals("l1", (ready.list as Load.Ready).value.single().loanId)
        assertEquals(2, loanReads)
    }

    @Test
    fun refreshKeepsTheListWhenTheServerCannotBeReached(): Unit = ApiHarness().use { h ->
        var up = true
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                !up -> MockResponse.Builder().code(503).build()
                request.url.encodedPath == "/api/me/loans" -> json(200, oneLoan)
                request.url.encodedPath == "/api/me/fines" -> json(200, "[]")
                request.url.encodedPath == "/api/me/wallet" -> json(200, walletJson)
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val vm = LoansViewModel(h.repo)
        runBlocking { withTimeout(5_000) { vm.state.first { it.list is Load.Ready } } }
        up = false
        vm.refresh()
        val after = vm.state.value.list
        assertTrue(after is Load.Ready && after.value.size == 1, "the loans stay on screen: $after")
    }
}
