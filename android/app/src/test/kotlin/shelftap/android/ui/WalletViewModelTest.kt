package shelftap.android.ui

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import mockwebserver3.MockResponse
import org.junit.Test
import shelftap.android.R
import shelftap.android.api.ApiHarness
import shelftap.android.api.TopupStatus

/**
 * Top-up polling lifecycle: polls while PENDING and visible, stops on PAID, EXPIRED, or leaving the screen. The balance is asked
 * again each time the screen comes into view, without the skeleton; plus the fee and ledger helpers of the screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WalletViewModelTest {
    private val noBills = """{"items":[]}"""
    private val initialWallet = """{"balanceVnd":50000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""
    private val paidWallet = """{"balanceVnd":150000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[{"txId":"tx1","amountVnd":100000,"kind":"TOPUP_QR","refId":"tp1","balanceAfter":150000,"at":"2026-12-15T10:00:00Z"}]}"""

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.IO.limitedParallelism(1))

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** A wallet answer and the bills answer that the view model asks for right after it. */
    private fun ApiHarness.enqueueWallet(body: String) {
        enqueue(200, body)
        enqueue(200, noBills)
    }

    private fun WalletViewModel.await(what: (WalletViewModel.UiState) -> Boolean) =
        runBlocking { withTimeout(5_000) { state.first(what) } }

    @Test
    fun pollingStopsWhenTopupBecomesPaidAndRefreshesWallet() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        h.enqueue(201, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PAID","expiresAt":"2026-12-15T10:10:00Z","paidAt":"2026-12-15T10:01:00Z"}""")
        h.enqueueWallet(paidWallet)

        vm.createTopup()
        val paidState = vm.await {
            it.topup?.status == TopupStatus.PAID && (it.wallet as? Load.Ready)?.value?.balanceVnd == 150_000L
        }
        assertEquals(TopupStatus.PAID, paidState.topup?.status)

        // Ensure no extra poll fires after PAID stopped the loop.
        runBlocking { kotlinx.coroutines.delay(60L) }
        assertEquals(7, h.server.requestCount)
        vm.stopPolling()
    }

    @Test
    fun pollingStopsWhenTopupExpires() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        h.enqueue(201, """{"topupId":"tp2","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp2|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp2","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp2|100000","status":"EXPIRED","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")

        vm.createTopup()
        val expiredState = vm.await { it.topup?.status == TopupStatus.EXPIRED }
        assertEquals(TopupStatus.EXPIRED, expiredState.topup?.status)

        runBlocking { kotlinx.coroutines.delay(60L) }
        assertEquals(4, h.server.requestCount)
        vm.stopPolling()
    }

    @Test
    fun pollingStopsWhenScreenLeaves() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 25L)
        vm.await { it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        h.enqueue(201, """{"topupId":"tp3","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp3|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp3","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp3|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp3","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp3|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")

        vm.createTopup()
        vm.await { it.topup?.topupId == "tp3" }
        vm.setScreenVisible(false)
        val countAtLeave = h.server.requestCount
        runBlocking { kotlinx.coroutines.delay(80L) }
        assertEquals(countAtLeave, h.server.requestCount)
    }

    @Test
    fun invalidAmountDoesNotSendTopupRequest() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        vm.onAmountChange("5000")
        vm.createTopup()
        assertNotNull(vm.state.value.amountError)
        assertNull(vm.state.value.topup)
        assertEquals(2, h.server.requestCount)
    }

    @Test
    fun aCardSessionIsAskedForThePasswordAndTheTopupIsCreatedOnceAfterIt() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.createTopup()
        val asked = vm.await { it.needsPassword }
        assertNull(asked.topup)
        assertNull(asked.topupError)
        assertEquals(false, asked.creatingTopup)

        h.enqueue(201, """{"topupId":"tp9","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp9|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        vm.stepUpDone()
        val created = vm.await { it.topup != null }
        assertEquals("tp9", created.topup?.topupId)
        assertEquals(false, created.needsPassword)
        vm.stopPolling()
        // wallet and bills, the refused create, the create again
        assertEquals(4, h.server.requestCount)
    }

    @Test
    fun aSecondStepUpAnswerAfterThePasswordShowsTheErrorInsteadOfLooping() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.createTopup()
        vm.await { it.needsPassword }
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.stepUpDone()
        val failed = vm.await { it.topupError != null }
        assertEquals(false, failed.needsPassword)
        assertEquals(4, h.server.requestCount)
    }

    @Test
    fun cancellingThePasswordDialogCreatesNoTopup() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.createTopup()
        vm.await { it.needsPassword }
        vm.stepUpDismissed()
        val after = vm.await { !it.needsPassword }
        assertNull(after.topup)
        assertNull(after.topupError)
        assertEquals(3, h.server.requestCount)
    }

    // --- The balance is asked again on coming back to the screen (money also moves at the kiosk and the desk) ---

    @Test
    fun comingBackToTheScreenShowsTheNewBalanceWithoutTheSkeleton() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo)
        vm.await { it.wallet is Load.Ready }
        vm.walletFetches.awaitIdle()

        // A top-up at the kiosk while the member was elsewhere in the app.
        h.server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body(initialWallet.replace("\"balanceVnd\":50000", "\"balanceVnd\":90000"))
                .headersDelay(200, TimeUnit.MILLISECONDS).build(),
        )
        h.enqueue(200, noBills)
        vm.refreshWallet()
        val during = vm.state.value.wallet
        assertTrue(during is Load.Ready && during.value.balanceVnd == 50_000L, "the old figures stay while it asks, no skeleton")
        val after = vm.await { (it.wallet as? Load.Ready)?.value?.balanceVnd == 90_000L }
        assertEquals(90_000L, (after.wallet as Load.Ready).value.balanceVnd)
        assertEquals(4, h.server.requestCount)
    }

    @Test
    fun aRefreshWhileTheFirstLoadRunsDoesNotAskTwice() = ApiHarness().use { h ->
        h.server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(initialWallet)
                .headersDelay(200, TimeUnit.MILLISECONDS).build(),
        )
        h.enqueue(200, noBills)
        val vm = WalletViewModel(h.repo)
        vm.refreshWallet() // the screen's resume effect fires right after the view model's own first load
        vm.await { it.wallet is Load.Ready }
        assertEquals(2, h.server.requestCount)
    }

    @Test
    fun aFailedRefreshKeepsTheFiguresWithTheMessageAboveThemAndTheNextOneClearsIt() = ApiHarness().use { h ->
        h.enqueueWallet(initialWallet)
        val vm = WalletViewModel(h.repo)
        vm.await { it.wallet is Load.Ready }
        vm.walletFetches.awaitIdle()

        h.enqueueProblem(500, "INTERNAL")
        vm.refreshWallet()
        val failed = vm.await { it.refreshError != null }
        assertTrue(failed.wallet is Load.Ready, "the figures stay, as the loans keep their list")
        vm.walletFetches.awaitIdle()

        h.enqueueWallet(initialWallet)
        vm.refreshWallet()
        assertEquals(null, vm.await { it.wallet is Load.Ready && it.refreshError == null }.refreshError)
        assertEquals(5, h.server.requestCount)
    }

    // --- Helpers of the screen ---

    @Test
    fun theFeeIsOverdueOnlyOnceTheDayItIsPaidUntilHasPassed() {
        val today = LocalDate.of(2026, 12, 15)
        assertTrue(feeOverdue("2026-12-14", today))
        assertFalse(feeOverdue("2026-12-15", today))
        assertFalse(feeOverdue("2027-01-31", today))
        assertFalse(feeOverdue(null, today)) // the kiosk reads a missing date as not due, too
        assertFalse(feeOverdue("not a date", today))
    }

    @Test
    fun amountsCarryTheirDirection() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("vi-VN"))
        try {
            assertEquals("+70.000 ₫", formatSignedVnd(70_000))
            assertEquals("\u221250.000 ₫", formatSignedVnd(-50_000))
            assertEquals("0 ₫", formatSignedVnd(0))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun transactionTimesAreShownDayFirstInTheLocalZone() {
        assertEquals("09/12/2026 08:00", formatDayTime("2026-12-09T01:00:00Z", ZoneId.of("Asia/Ho_Chi_Minh")))
        assertEquals("garbled", formatDayTime("garbled"))
    }

    @Test
    fun everyLedgerKindHasAName() {
        assertEquals(R.string.wallet_tx_topup_qr, walletKindLabel(shelftap.android.api.WalletTxKind.TOPUP_QR))
        assertEquals(R.string.wallet_tx_topup_cash, walletKindLabel(shelftap.android.api.WalletTxKind.TOPUP_CASH))
        assertEquals(R.string.wallet_tx_annual_fee, walletKindLabel(shelftap.android.api.WalletTxKind.ANNUAL_FEE))
        assertEquals(R.string.wallet_tx_fine_payment, walletKindLabel(shelftap.android.api.WalletTxKind.FINE_PAYMENT))
        assertEquals(R.string.wallet_tx_refund_cash, walletKindLabel(shelftap.android.api.WalletTxKind.REFUND_CASH))
        assertEquals(R.string.wallet_tx_charge_refund, walletKindLabel(shelftap.android.api.WalletTxKind.CHARGE_REFUND))
        assertEquals(R.string.wallet_tx_other, walletKindLabel(shelftap.android.api.WalletTxKind.OTHER))
    }
}
