package shelftap.android.ui

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.api.ReservationStatus

/** The first load is done: every answer came (a quiet refresh while a fetch runs is skipped by design). */
internal fun Fetches.awaitIdle() {
    val until = System.currentTimeMillis() + 5_000
    while (running) {
        check(System.currentTimeMillis() < until) { "the fetch did not end" }
        Thread.sleep(5)
    }
}

/** Answers by path from [bodies] (read at each request, so a test can change them), counts the requests, delays when asked. */
internal class PathServer(h: ApiHarness) {
    val bodies = ConcurrentHashMap<String, Pair<Int, String>>()
    val delayMs = ConcurrentHashMap<String, Long>()
    val counts = ConcurrentHashMap<String, AtomicInteger>()

    /** True: every request is cut at once, as when the phone has no network or the server is down (an [shelftap.android.api.ApiException.Network]). */
    @Volatile var down = false

    init {
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                counts.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
                if (down) return MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build()
                val (code, body) = bodies[path] ?: return MockResponse.Builder().code(404).build()
                return MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body)
                    .headersDelay(delayMs[path] ?: 0L, TimeUnit.MILLISECONDS).build()
            }
        }
    }

    fun count(path: String) = counts[path]?.get() ?: 0
}

/**
 * Loans, reservations, history and wallet ask the server again (pull to refresh, and loans, reservations and wallet also on coming
 * back to the screen): what changed at the desk shows without signing out, the list stays on screen while it asks, and nothing is
 * asked twice at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenRefreshTest {
    private val loanJson =
        """{"loanId":"l1","copyId":"c1","titleId":"t1","title":"Truyện Kiều","barcode":"SHELF-0001","outAt":"2026-12-15T00:00:00Z","dueAt":"2026-12-29T00:00:00Z","returnedAt":null,"renewals":0,"renewable":true}"""
    private val walletJson = """{"balanceVnd":20000,"feePaidUntil":"2027-01-01","annualFeeVnd":50000,"transactions":[]}"""

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()


    private fun <T> kotlinx.coroutines.flow.StateFlow<T>.await(what: (T) -> Boolean): T =
        try { runBlocking { withTimeout(5_000) { first(what) } } } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("timed out; last value: $value", e)
        }

    private fun problem(code: String) = """{"type":"about:blank","title":"x","status":500,"code":"$code","detail":"secret detail 123"}"""

    // --- Loans ---

    @Test
    fun aLoanMadeAtTheDeskShowsOnComingBackWithoutTheSkeleton(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/loans"] = 200 to "[]"
        s.bodies["/api/me/fines"] = 200 to "[]"
        s.bodies["/api/me/wallet"] = 200 to walletJson
        val vm = LoansViewModel(h.repo)
        vm.state.await { (it.list as? Load.Ready)?.value?.isEmpty() == true }
        vm.fetches.awaitIdle()

        // The librarian lends a book at the desk while the member is elsewhere in the app.
        s.bodies["/api/me/loans"] = 200 to "[$loanJson]"
        s.delayMs["/api/me/loans"] = 200L
        vm.refresh()
        assertTrue(vm.state.value.list is Load.Ready, "the old list stays while it asks, no skeleton")
        assertFalse(vm.refreshing.value, "a quiet refresh turns no indicator")

        val after = vm.state.await { (it.list as? Load.Ready)?.value?.size == 1 }
        assertEquals("Truyện Kiều", (after.list as Load.Ready).value.single().title)
        assertEquals(2, s.count("/api/me/loans"))
        assertEquals(2, s.count("/api/me/wallet"), "the balance is asked again with the loans")
    }

    @Test
    fun aPullTurnsTheIndicatorUntilTheAnswerAndAFailureKeepsTheList(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/loans"] = 200 to "[$loanJson]"
        s.bodies["/api/me/fines"] = 200 to "[]"
        s.bodies["/api/me/wallet"] = 200 to walletJson
        val vm = LoansViewModel(h.repo)
        vm.state.await { it.list is Load.Ready }
        vm.fetches.awaitIdle()

        s.delayMs["/api/me/loans"] = 200L
        vm.refresh(pulled = true)
        assertTrue(vm.refreshing.value)
        vm.refreshing.await { !it }
        vm.fetches.awaitIdle()

        s.delayMs.clear()
        s.bodies["/api/me/loans"] = 500 to problem("INTERNAL")
        vm.refresh(pulled = true)
        val failed = vm.state.await { it.error != null }
        assertEquals(1, (failed.list as Load.Ready).value.size, "the list is kept, the error is said above it")
        vm.refreshing.await { !it }
        vm.fetches.awaitIdle()

        s.bodies["/api/me/loans"] = 200 to "[$loanJson]"
        vm.refresh(pulled = true)
        vm.state.await { it.error == null }
    }

    @Test
    fun theResumeRightAfterTheFirstLoadDoesNotAskTwice(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/loans"] = 200 to "[]"
        s.bodies["/api/me/fines"] = 200 to "[]"
        s.bodies["/api/me/wallet"] = 200 to walletJson
        s.delayMs["/api/me/loans"] = 200L
        val vm = LoansViewModel(h.repo)
        vm.refresh() // the screen's resume effect fires right after the view model's own first load
        vm.state.await { it.list is Load.Ready }
        assertEquals(1, s.count("/api/me/loans"))
    }

    @Test
    fun aPullWhileAQuietRefreshRunsAsksOnceAndStillTurnsTheIndicator(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/loans"] = 200 to "[]"
        s.bodies["/api/me/fines"] = 200 to "[]"
        s.bodies["/api/me/wallet"] = 200 to walletJson
        val vm = LoansViewModel(h.repo)
        vm.state.await { it.list is Load.Ready }
        vm.fetches.awaitIdle()

        s.delayMs["/api/me/loans"] = 200L
        vm.refresh()
        vm.refresh(pulled = true)
        assertTrue(vm.refreshing.value)
        vm.refreshing.await { !it }
        assertEquals(2, s.count("/api/me/loans"))
    }

    @Test
    fun aPullDuringTheFirstLoadTurnsTheIndicatorOnlyUntilThatLoadEnds(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/loans"] = 200 to "[$loanJson]"
        s.bodies["/api/me/fines"] = 200 to "[]"
        s.bodies["/api/me/wallet"] = 200 to walletJson
        s.delayMs["/api/me/wallet"] = 200L // the loans are on screen, the balance is still on its way
        val vm = LoansViewModel(h.repo)
        vm.state.await { it.list is Load.Ready }
        vm.refresh(pulled = true)
        vm.refreshing.await { !it } // it used to stay on for ever: the fetch had "ended" before its answers came
        assertEquals(1, s.count("/api/me/wallet"))
    }

    // --- Reservations ---

    @Test
    fun aReservationThatBecameReadyShowsOnComingBack(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        val waiting = """[{"reservationId":"r1","titleId":"t1","title":"Effective Java","placedAt":"2026-12-15T00:00:00Z","readyAt":null,"status":"WAITING"}]"""
        s.bodies["/api/me/reservations"] = 200 to waiting
        val vm = ReservationsViewModel(h.repo)
        vm.state.await { it.list is Load.Ready }
        vm.fetches.awaitIdle()

        // A copy is returned at the desk and held for the member.
        s.bodies["/api/me/reservations"] = 200 to waiting.replace("\"readyAt\":null", "\"readyAt\":\"2026-12-16T01:00:00Z\"").replace("WAITING", "READY")
        vm.refresh()
        val ready = vm.state.await { (it.list as? Load.Ready)?.value?.single()?.status == ReservationStatus.READY }
        assertNotNull((ready.list as Load.Ready).value.single().readyAt)
        assertEquals(2, s.count("/api/me/reservations"))
    }

    // --- History ---

    @Test
    fun aPullAddsABookReturnedAtTheDeskAndARefusedCardSessionGetsThePasswordCard(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/history"] = 200 to "[]"
        val vm = HistoryViewModel(h.repo)
        vm.state.await { it.items is Load.Ready }
        vm.fetches.awaitIdle()

        s.bodies["/api/me/history"] = 200 to """[{"titleId":"t1","title":"Truyện Kiều","outAt":"2026-12-15T00:00:00Z","returnedAt":"2026-12-16T00:00:00Z"}]"""
        vm.refresh()
        vm.state.await { (it.items as? Load.Ready)?.value?.size == 1 }
        vm.refreshing.await { !it }
        vm.fetches.awaitIdle()

        s.bodies["/api/me/history"] = 403 to """{"type":"about:blank","title":"x","status":403,"code":"STEP_UP_REQUIRED"}"""
        vm.refresh()
        vm.state.await { it.needsPassword }
    }

    @Test
    fun theHistoryAsksAgainOnComingBackToTheScreenLikeTheLoans(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/history"] = 200 to "[]"
        val vm = HistoryViewModel(h.repo)
        vm.state.await { it.items is Load.Ready }
        vm.fetches.awaitIdle()

        // A book is borrowed and returned at the desk while the member looks at the catalog.
        s.bodies["/api/me/history"] = 200 to """[{"titleId":"t1","title":"Lão Hạc","outAt":"2026-12-15T00:00:00Z","returnedAt":"2026-12-16T00:00:00Z"}]"""
        vm.refresh() // the screen's resume effect
        assertTrue(vm.state.value.items is Load.Ready, "the list stays while it asks, no skeleton")
        assertFalse(vm.refreshing.value, "coming back turns no indicator")
        vm.state.await { (it.items as? Load.Ready)?.value?.size == 1 }
        assertEquals(2, s.count("/api/me/history"))
    }

    @Test
    fun aHistoryPullWithNoNetworkKeepsTheListWithTheMessageAndTheNextAskRecovers(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        val book = """{"titleId":"t1","title":"Truyện Kiều","outAt":"2026-12-15T00:00:00Z","returnedAt":"2026-12-16T00:00:00Z"}"""
        val other = book.replace("t1", "t2").replace("Truyện Kiều", "Lão Hạc")
        s.bodies["/api/me/history"] = 200 to "[$book]"
        val vm = HistoryViewModel(h.repo)
        vm.state.await { it.items is Load.Ready }
        vm.fetches.awaitIdle()

        s.down = true
        vm.refresh(pulled = true)
        val offline = vm.state.await { it.error != null }
        assertEquals(1, (offline.items as Load.Ready).value.size, "the cached list is kept, not a full-screen 'no connection'")
        assertFalse(offline.needsPassword)
        vm.refreshing.await { !it }
        vm.fetches.awaitIdle()

        // Back online: coming back to the screen (no Retry button) brings the list up to date and clears the message.
        s.down = false
        s.bodies["/api/me/history"] = 200 to "[$book,$other]"
        vm.refresh()
        val back = vm.state.await { (it.items as? Load.Ready)?.value?.size == 2 }
        assertEquals(null, back.error)
    }

    @Test
    fun aHistoryFirstLoadThatFailedOfflineLoadsAgainOnComingBack(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.down = true
        val vm = HistoryViewModel(h.repo)
        vm.state.await { it.items is Load.Failed }
        vm.fetches.awaitIdle()

        s.down = false
        s.bodies["/api/me/history"] = 200 to "[]"
        vm.refresh()
        vm.state.await { it.items is Load.Ready }
    }

    @Test
    fun theHistoryPasswordCardIsNotAskedAgainOnComingBack(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/history"] = 403 to """{"type":"about:blank","title":"x","status":403,"code":"STEP_UP_REQUIRED"}"""
        val vm = HistoryViewModel(h.repo)
        vm.state.await { it.needsPassword }
        vm.fetches.awaitIdle()

        vm.refresh()
        vm.refresh(pulled = true)
        assertEquals(1, s.count("/api/me/history"), "a card session is refused once; asking on every return would only be refused again")
        assertTrue(vm.state.value.needsPassword)
    }

    // --- Wallet ---

    @Test
    fun aWalletPullWithNoNetworkKeepsTheFiguresWithTheMessageAndTheNextAskRecovers(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/wallet"] = 200 to walletJson
        val vm = WalletViewModel(h.repo)
        vm.state.await { it.wallet is Load.Ready }
        vm.walletFetches.awaitIdle()

        s.down = true
        vm.refreshWallet(pulled = true)
        val offline = vm.state.await { it.refreshError != null }
        assertEquals(20_000L, (offline.wallet as Load.Ready).value.balanceVnd, "the figures stay, not a full-screen 'no connection'")
        vm.refreshing.await { !it }
        vm.walletFetches.awaitIdle()

        s.down = false
        s.bodies["/api/me/wallet"] = 200 to walletJson.replace("20000", "70000")
        vm.refreshWallet() // the screen comes back into view
        val back = vm.state.await { (it.wallet as? Load.Ready)?.value?.balanceVnd == 70_000L }
        assertEquals(null, back.refreshError)
        vm.stopPolling()
    }

    @Test
    fun aWalletPullTurnsTheIndicatorAndShowsTheNewBalance(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/me/wallet"] = 200 to walletJson
        val vm = WalletViewModel(h.repo)
        vm.state.await { it.wallet is Load.Ready }
        vm.walletFetches.awaitIdle()

        s.bodies["/api/me/wallet"] = 200 to walletJson.replace("20000", "70000")
        s.delayMs["/api/me/wallet"] = 200L
        vm.refreshWallet(pulled = true)
        assertTrue(vm.refreshing.value)
        assertTrue(vm.state.value.wallet is Load.Ready, "the figures stay while it asks")
        vm.state.await { (it.wallet as? Load.Ready)?.value?.balanceVnd == 70_000L }
        vm.refreshing.await { !it }
        vm.stopPolling()
    }
}
