package shelftap.android.ui

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.R
import shelftap.android.api.ApiHarness
import shelftap.android.api.ReportKind
import shelftap.android.api.ReportSource
import shelftap.android.api.TopupStatus

/** "To pay" on the wallet (covered, short, nothing owed, double tap) and the lost or damaged report on a loan. */
@OptIn(ExperimentalCoroutinesApi::class)
class BillsAndReportTest {
    private val viewModels = TestViewModels()
    private val sent = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.IO.limitedParallelism(1)) // real time: the top-up poll waits on delay()

    @After
    fun tearDown() {
        viewModels.clearAndJoin()
        Dispatchers.resetMain()
    }

    private fun json(body: String, code: Int = 200, delayMs: Long = 0) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).headersDelay(delayMs, TimeUnit.MILLISECONDS).build()

    private fun problem(status: Int, code: String) = json("""{"title":"t","status":$status,"code":"$code"}""", status)

    private fun ApiHarness.serve(answer: (String) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.url.encodedPath}"
                sent += (call + " " + request.body?.utf8().orEmpty()).trim()
                return answer(call) ?: MockResponse.Builder().code(404).build()
            }
        }
    }

    private fun wallet(balance: Long) = json("""{"balanceVnd":$balance,"feePaidUntil":"2026-01-01","annualFeeVnd":50000,"transactions":[]}""")

    private fun bills(balance: Long, shortfall: Long) = json(
        """{"items":[{"kind":"ANNUAL_FEE","refId":null,"title":null,"amountVnd":50000,"listPriceVnd":100000,"discountPercent":50,"since":"2026-01-01"},
            {"kind":"FINE","refId":"f1","title":"Số đỏ","amountVnd":150000,"since":"2026-12-01","fineKind":"LOST"}],
            "totalVnd":200000,"balanceVnd":$balance,"shortfallVnd":$shortfall}""",
    )

    private val nothingOwed get() = json("""{"items":[],"totalVnd":0,"balanceVnd":100000,"shortfallVnd":0}""")

    private fun wallets(h: ApiHarness) = viewModels.track(WalletViewModel(h.repo, pollIntervalMs = 10L))

    private fun WalletViewModel.await(what: (WalletViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    private fun count(call: String) = sent.count { it.startsWith(call) }

    @Test
    fun aCoveredBalancePaysEverythingOnceEvenWhenTappedTwice() = ApiHarness().use { h ->
        var paid = false
        h.serve {
            when (it) {
                "GET /api/me/wallet" -> wallet(if (paid) 100_000 else 300_000)
                "GET /api/me/bills" -> if (paid) nothingOwed else bills(300_000, 0)
                "POST /api/me/bills/pay" -> { paid = true; json("""{"items":[],"totalVnd":0,"balanceVnd":100000,"shortfallVnd":0}""", delayMs = 100) }
                else -> null
            }
        }
        val vm = wallets(h)
        vm.await { it.wallet is Load.Ready && it.bills?.items?.size == 2 }

        vm.payAll()
        vm.payAll()
        vm.settleByTopup()
        val done = vm.await { it.paidVnd != null && !it.paying }

        assertEquals(200_000L, done.paidVnd)
        assertEquals(emptyList(), done.bills?.items)
        assertEquals(100_000L, (done.wallet as Load.Ready).value.balanceVnd)
        assertEquals(1, count("POST /api/me/bills/pay"))
        assertEquals(0, count("POST /api/me/topups"))
    }

    @Test
    fun aShortBalanceTopsUpTheRestAndTheBillsAreAskedAgain() = ApiHarness().use { h ->
        var paid = false
        fun topup(status: String) = """{"topupId":"tp1","amountVnd":170000,"qrPayload":"SHELFTAP-TOPUP|tp1|170000","status":"$status","expiresAt":"2026-12-15T10:10:00Z","settle":true}"""
        h.serve {
            when (it) {
                "GET /api/me/wallet" -> wallet(if (paid) 0 else 30_000)
                "GET /api/me/bills" -> if (paid) nothingOwed else bills(30_000, 170_000)
                "POST /api/me/topups" -> json(topup("PENDING"), 201, delayMs = 100)
                "GET /api/me/topups/tp1" -> { paid = true; json(topup("PAID")) }
                else -> null
            }
        }
        val vm = wallets(h)
        vm.await { it.bills?.shortfallVnd == 170_000L && it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        vm.settleByTopup()
        vm.settleByTopup()
        val done = vm.await { it.topup?.status == TopupStatus.PAID && it.bills?.items?.isEmpty() == true }

        assertEquals(true, done.topup?.settle)
        assertEquals(listOf("""POST /api/me/topups {"settle":true}"""), sent.filter { it.startsWith("POST") })
    }

    @Test
    fun nothingOwedSaysSoAndAnOlderServerShowsNoBills() = ApiHarness().use { h ->
        var old = false
        h.serve {
            when (it) {
                "GET /api/me/wallet" -> wallet(100_000)
                "GET /api/me/bills" -> if (old) null else nothingOwed
                else -> null
            }
        }
        val vm = wallets(h)
        assertEquals(emptyList(), vm.await { it.wallet is Load.Ready }.bills?.items)

        old = true
        vm.load()
        val state = vm.await { it.wallet is Load.Ready && it.bills == null }
        assertNull(state.billsError)
    }

    @Test
    fun aFailedPaymentSaysWhyAndReadsTheBillsAgain() = ApiHarness().use { h ->
        var refused = false
        h.serve {
            when (it) {
                "GET /api/me/wallet" -> wallet(if (refused) 30_000 else 300_000)
                "GET /api/me/bills" -> if (refused) bills(30_000, 170_000) else bills(300_000, 0)
                "POST /api/me/bills/pay" -> { refused = true; problem(409, "INSUFFICIENT_BALANCE") }
                else -> null
            }
        }
        val vm = wallets(h)
        vm.await { it.wallet is Load.Ready }

        vm.payAll()
        val state = vm.await { it.payError != null && !it.paying }

        assertEquals(R.string.err_insufficient_balance, state.payError?.id)
        assertEquals(170_000L, state.bills?.shortfallVnd)
        assertNull(state.paidVnd)
    }

    @Test
    fun aCardSessionPaysOnceAfterThePassword() = ApiHarness().use { h ->
        var attempts = 0
        h.serve {
            when (it) {
                "GET /api/me/wallet" -> wallet(300_000)
                "GET /api/me/bills" -> if (attempts > 1) nothingOwed else bills(300_000, 0)
                "POST /api/me/bills/pay" -> if (++attempts == 1) problem(403, "STEP_UP_REQUIRED") else json("""{"items":[]}""")
                else -> null
            }
        }
        val vm = wallets(h)
        vm.await { it.wallet is Load.Ready }

        vm.payAll()
        vm.await { it.needsPassword && !it.paying }
        vm.stepUpDone()
        vm.await { it.paidVnd == 200_000L && !it.paying }

        assertEquals(2, count("POST /api/me/bills/pay"))
    }

    @Test
    fun aLoanIsReportedAndTheReportWithdrawn() = ApiHarness().use { h ->
        var reported = false
        fun loan() = """{"loanId":"l1","copyId":"c1","titleId":"t1","title":"Số đỏ","barcode":"BC01","outAt":"2026-12-01T00:00:00Z","dueAt":"2027-01-15T00:00:00Z","renewals":0,
            "renewable":${!reported},"ticketCode":"PM-000123","replacementVnd":150000,
            "report":${if (reported) """{"kind":"DAMAGED","source":"MEMBER","reportedAt":"2026-12-20T00:00:00Z"}""" else "null"}}"""
        h.serve {
            when (it) {
                "GET /api/me/loans" -> json("[${loan()}]")
                "GET /api/me/fines" -> json("[]")
                "GET /api/me/wallet" -> wallet(0)
                "POST /api/me/loans/l1/report" -> { reported = true; json(loan(), 201) }
                "DELETE /api/me/loans/l1/report" -> { reported = false; MockResponse.Builder().code(204).build() }
                else -> null
            }
        }
        val vm = viewModels.track(LoansViewModel(h.repo))
        fun loanWhen(open: Boolean) = runBlocking {
            withTimeout(5_000) {
                vm.state.first { s -> s.busyId == null && (s.list as? Load.Ready)?.value?.single()?.let { (it.report != null) == open } == true }
            }
        }.let { (it.list as Load.Ready).value.single() }
        val before = loanWhen(open = false)
        assertEquals("PM-000123", before.ticketCode)
        assertEquals(150_000L, before.replacementVnd)

        vm.report(before, ReportKind.DAMAGED)
        val after = loanWhen(open = true)
        assertEquals(ReportSource.MEMBER, after.report?.source)
        assertEquals(1, count("""POST /api/me/loans/l1/report {"kind":"DAMAGED"}"""))

        vm.withdrawReport(after)
        assertNull(loanWhen(open = false).report)
        assertEquals(1, count("DELETE /api/me/loans/l1/report"))
    }
}
