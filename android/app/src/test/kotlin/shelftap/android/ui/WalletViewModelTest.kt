package shelftap.android.ui

import kotlin.test.assertEquals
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
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.api.TopupStatus

/** Top-up polling lifecycle: polls while PENDING and visible, stops on PAID, EXPIRED, or leaving the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class WalletViewModelTest {
    private val initialWallet = """{"balanceVnd":50000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""
    private val paidWallet = """{"balanceVnd":150000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[{"txId":"tx1","amountVnd":100000,"kind":"TOPUP_QR","refId":"tp1","balanceAfter":150000,"at":"2026-12-15T10:00:00Z"}]}"""

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.IO.limitedParallelism(1))

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun WalletViewModel.await(what: (WalletViewModel.UiState) -> Boolean) =
        runBlocking { withTimeout(5_000) { state.first(what) } }

    @Test
    fun pollingStopsWhenTopupBecomesPaidAndRefreshesWallet() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        h.enqueue(201, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp1","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp1|100000","status":"PAID","expiresAt":"2026-12-15T10:10:00Z","paidAt":"2026-12-15T10:01:00Z"}""")
        h.enqueue(200, paidWallet)

        vm.createTopup()
        val paidState = vm.await {
            it.topup?.status == TopupStatus.PAID && (it.wallet as? Load.Ready)?.value?.balanceVnd == 150_000L
        }
        assertEquals(TopupStatus.PAID, paidState.topup?.status)

        // Ensure no extra poll fires after PAID stopped the loop.
        runBlocking { kotlinx.coroutines.delay(60L) }
        assertEquals(5, h.server.requestCount)
        vm.stopPolling()
    }

    @Test
    fun pollingStopsWhenTopupExpires() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }
        vm.setScreenVisible(true)

        h.enqueue(201, """{"topupId":"tp2","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp2|100000","status":"PENDING","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")
        h.enqueue(200, """{"topupId":"tp2","amountVnd":100000,"qrPayload":"SHELFTAP-TOPUP|tp2|100000","status":"EXPIRED","expiresAt":"2026-12-15T10:10:00Z","paidAt":null}""")

        vm.createTopup()
        val expiredState = vm.await { it.topup?.status == TopupStatus.EXPIRED }
        assertEquals(TopupStatus.EXPIRED, expiredState.topup?.status)

        runBlocking { kotlinx.coroutines.delay(60L) }
        assertEquals(3, h.server.requestCount)
        vm.stopPolling()
    }

    @Test
    fun pollingStopsWhenScreenLeaves() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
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
        h.enqueue(200, initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        vm.onAmountChange("5000")
        vm.createTopup()
        assertNotNull(vm.state.value.amountError)
        assertNull(vm.state.value.topup)
        assertEquals(1, h.server.requestCount)
    }

    @Test
    fun aCardSessionIsAskedForThePasswordAndTheTopupIsCreatedOnceAfterIt() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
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
        // wallet, the refused create, the create again
        assertEquals(3, h.server.requestCount)
    }

    @Test
    fun aSecondStepUpAnswerAfterThePasswordShowsTheErrorInsteadOfLooping() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.createTopup()
        vm.await { it.needsPassword }
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.stepUpDone()
        val failed = vm.await { it.topupError != null }
        assertEquals(false, failed.needsPassword)
        assertEquals(3, h.server.requestCount)
    }

    @Test
    fun cancellingThePasswordDialogCreatesNoTopup() = ApiHarness().use { h ->
        h.enqueue(200, initialWallet)
        val vm = WalletViewModel(h.repo, pollIntervalMs = 10L)
        vm.await { it.wallet is Load.Ready }

        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.createTopup()
        vm.await { it.needsPassword }
        vm.stepUpDismissed()
        val after = vm.await { !it.needsPassword }
        assertNull(after.topup)
        assertNull(after.topupError)
        assertEquals(2, h.server.requestCount)
    }
}
