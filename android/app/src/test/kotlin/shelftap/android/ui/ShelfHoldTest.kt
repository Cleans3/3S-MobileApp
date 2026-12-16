package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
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

/**
 * The book page's reserve button under the shelf-hold rule (SPEC.md §6.3): no copy on the shelf reserves, one copy is left for whoever
 * comes in, two or more hold one to collect, and a second copy of the same title once more.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShelfHoldTest {
    private fun title(available: Int, total: Int = 4) =
        """{"titleId":"t1","isbn":"9780451526342","title":"Animal Farm","authors":["George Orwell"],"subjects":["Fiction"],""" +
            """"coverUrl":null,"copiesAvailable":$available,"copiesTotal":$total}"""

    private val holdUntil = "2026-12-18T03:00:00Z"
    private val shelfHold =
        """{"reservationId":"r1","titleId":"t1","title":"Animal Farm","placedAt":"2026-12-16T03:00:00Z","readyAt":"2026-12-16T03:00:00Z",""" +
            """"status":"READY","fromShelf":true,"holdUntil":"$holdUntil"}"""

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun <T> StateFlow<T>.await(what: (T) -> Boolean): T =
        try { runBlocking { withTimeout(5_000) { first(what) } } } catch (e: TimeoutCancellationException) {
            throw AssertionError("timed out; last value: $value", e)
        }

    @Test
    fun theButtonFollowsTheCopiesOnTheShelf() {
        assertEquals(ReserveMode.RESERVE, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 0, heldHere = 0))
        assertEquals(ReserveMode.LAST_COPY, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 1, heldHere = 0))
        assertEquals(ReserveMode.HOLD, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 2, heldHere = 0))
        assertEquals(ReserveMode.HOLD_MORE, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 3, heldHere = 1))
        assertEquals(ReserveMode.HELD, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 1, heldHere = 1), "one left: it stays")
        assertEquals(ReserveMode.HELD, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = 5, heldHere = 2), "two of one title at most")
        assertEquals(ReserveMode.RESERVE, reserveModeOf(busy = false, reserved = false, guest = false, shelfCopies = -1, heldHere = 0), "offline count: the server decides")
        assertEquals(ReserveMode.LOGIN, reserveModeOf(busy = false, reserved = false, guest = true, shelfCopies = 3, heldHere = 0))
        assertEquals(ReserveMode.SENDING, reserveModeOf(busy = true, reserved = false, guest = false, shelfCopies = 3, heldHere = 0))
        assertEquals(ReserveMode.RESERVED, reserveModeOf(busy = false, reserved = true, guest = false, shelfCopies = 0, heldHere = 0))
        assertTrue(ReserveMode.HOLD.enabled && ReserveMode.HOLD_MORE.enabled && ReserveMode.RESERVE.enabled)
        assertTrue(!ReserveMode.LAST_COPY.enabled && !ReserveMode.HELD.enabled)
    }

    @Test
    fun aShelfHoldSaysWhenToCollectAndCountsTheShelfAgain(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 3)
        val vm = TitleViewModel(h.repo, "t1", nowMs = { 0L })
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()

        s.bodies["/api/reservations"] = 201 to shelfHold
        s.bodies["/api/titles/t1"] = 200 to title(available = 2)
        vm.reserve()
        val after = vm.state.await { !it.busy && it.heldHere == 1 && (it.title as? Load.Ready)?.value?.copiesAvailable == 2 }
        val until = formatDayTime(holdUntil)
        assertEquals(until, after.holdUntil)
        assertEquals(uiText(R.string.title_held_msg, until), after.message)
        assertTrue(!after.reserved, "a shelf hold is not a queued reservation")
        assertEquals(ReserveMode.HOLD_MORE, reserveModeOf(after.busy, after.reserved, false, 2, after.heldHere), "a second copy may be held")
    }

    private fun hold(id: String, until: String, titleId: String = "t1") =
        """{"reservationId":"$id","titleId":"$titleId","title":"Animal Farm","placedAt":"2026-12-16T03:00:00Z",""" +
            """"readyAt":"2026-12-16T03:00:00Z","status":"READY","fromShelf":true,"holdUntil":"$until"}"""

    private fun signedIn(h: ApiHarness, s: PathServer) {
        s.bodies["/api/auth/login"] = 200 to ApiHarness.tokenPair("at1", "rt1")
        runBlocking { h.session.login("an@x.vn", "pw") }
    }

    @Test
    fun aReopenedPageKnowsTheCopiesAlreadyHeld(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        signedIn(h, s)
        s.bodies["/api/titles/t1"] = 200 to title(available = 3)
        val later = "2026-12-18T09:00:00Z"
        s.bodies["/api/me/reservations"] = 200 to
            "[${hold("r1", holdUntil)},${hold("r2", later)},${hold("r9", later, titleId = "t2")}]"
        // A new page for the book, as after leaving it and coming back: it starts from nothing.
        val vm = TitleViewModel(h.repo, "t1", nowMs = { 0L })
        val st = vm.state.await { it.title is Load.Ready && it.heldHere == 2 }
        assertEquals(formatDayTime(later), st.holdUntil, "the last of this book's holds")
        assertTrue(!st.reserved)
        assertEquals(ReserveMode.HELD, reserveModeOf(st.busy, st.reserved, false, 3, st.heldHere), "no third copy is offered")
    }

    @Test
    fun aReopenedPageKnowsAQueuedReservation(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        signedIn(h, s)
        s.bodies["/api/titles/t1"] = 200 to title(available = 0)
        s.bodies["/api/me/reservations"] = 200 to
            """[{"reservationId":"r3","titleId":"t1","title":"Animal Farm","placedAt":"2026-12-16T03:00:00Z","status":"WAITING"}]"""
        val vm = TitleViewModel(h.repo, "t1", nowMs = { 0L })
        val st = vm.state.await { it.title is Load.Ready && it.reserved }
        assertEquals(0, st.heldHere)
    }

    @Test
    fun aGuestPageAsksForNoReservations(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 3)
        val vm = TitleViewModel(h.repo, "t1", nowMs = { 0L })
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()
        assertEquals(0, s.count("/api/me/reservations"))
        assertEquals(0, vm.state.value.heldHere)
    }

    @Test
    fun overTheLimitSaysWhyAndCountsTheShelfAgain(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 3)
        val vm = TitleViewModel(h.repo, "t1", nowMs = { 0L })
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()

        s.bodies["/api/reservations"] = 409 to """{"type":"about:blank","title":"t","status":409,"code":"HOLD_LIMIT_REACHED"}"""
        vm.reserve()
        val after = vm.state.await { !it.busy && it.error != null }
        assertEquals(uiText(R.string.err_hold_limit), after.error)
        assertEquals(0, after.heldHere)
        assertEquals(2, s.count("/api/titles/t1"), "asked again")
    }
}
