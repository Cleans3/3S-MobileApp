package shelftap.android.ui

import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import shelftap.android.api.ApiHarness

/**
 * The book page asks the server again each time it opens, unless its answer is younger than 15 seconds (the catalog routes share
 * 120 requests a minute per address, a whole library Wi-Fi); a pull always asks. The catalog list refreshes by a pull.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogRefreshTest {
    private fun title(available: Int, total: Int = 2, cover: String? = null) =
        """{"titleId":"t1","isbn":"9780134685991","title":"Effective Java","authors":["Joshua Bloch"],"subjects":["Java"],""" +
            """"coverUrl":${cover?.let { "\"$it\"" } ?: "null"},"copiesAvailable":$available,"copiesTotal":$total}"""

    private fun summary(id: String, name: String) =
        """{"titleId":"$id","isbn":"978000000000$id","title":"$name","authors":["A"],"subjects":["Java"],"coverUrl":null,"copiesAvailable":1}"""

    private fun page(vararg items: String) = """{"items":[${items.joinToString(",")}],"page":0,"size":20,"total":${items.size}}"""

    private val viewModels = TestViewModels()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        viewModels.clearAndJoin()
        Dispatchers.resetMain()
    }

    private fun <T : androidx.lifecycle.ViewModel> track(vm: T): T = viewModels.track(vm)

    private fun CatalogViewModel.awaitIdle() {
        val until = System.currentTimeMillis() + 5_000
        while (busy) {
            check(System.currentTimeMillis() < until) { "the catalog fetch did not end" }
            Thread.sleep(5)
        }
    }

    private fun <T> StateFlow<T>.await(what: (T) -> Boolean): T =
        try { runBlocking { withTimeout(5_000) { first(what) } } } catch (e: TimeoutCancellationException) {
            throw AssertionError("timed out; last value: $value", e)
        }

    // --- The book page ---

    @Test
    fun reopeningTheBookAsksAgainOnlyOnceItsAnswerIsFifteenSecondsOld(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        val now = AtomicLong(1_000_000)
        s.bodies["/api/titles/t1"] = 200 to title(available = 1)
        val vm = track(TitleViewModel(h.repo, "t1", nowMs = now::get))
        vm.state.await { (it.title as? Load.Ready)?.value?.copiesAvailable == 1 }
        vm.fetches.awaitIdle()
        vm.refresh() // the page's resume effect right after its first answer: nothing to ask
        assertEquals(1, s.count("/api/titles/t1"))

        // Someone borrows the last copy on the shelf.
        s.bodies["/api/titles/t1"] = 200 to title(available = 0)
        now.addAndGet(TitleViewModel.FRESH_MS - 1)
        vm.refresh()
        assertEquals(1, s.count("/api/titles/t1"), "back and forth within 15 s: the answer it has is shown again")

        now.addAndGet(1)
        vm.refresh()
        val after = vm.state.await { (it.title as? Load.Ready)?.value?.copiesAvailable == 0 }
        assertEquals(2, (after.title as Load.Ready).value.copiesTotal)
        assertEquals(2, s.count("/api/titles/t1"))
    }

    @Test
    fun aPullAlwaysAsksAndTurnsTheIndicator(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 1)
        val vm = track(TitleViewModel(h.repo, "t1", nowMs = { 0L }))
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()

        s.bodies["/api/titles/t1"] = 200 to title(available = 1, cover = "https://covers.example/effective-java.jpg")
        s.delayMs["/api/titles/t1"] = 200L
        vm.refresh(pulled = true) // the clock has not moved: inside the window, and still asked
        assertTrue(vm.refreshing.value)
        val after = vm.state.await { (it.title as? Load.Ready)?.value?.coverUrl != null }
        assertNotNull((after.title as Load.Ready).value.coverUrl, "a cover the librarian fixed shows after a pull")
        vm.refreshing.await { !it }
        assertEquals(2, s.count("/api/titles/t1"))
        viewModels.clearAndJoin()
    }

    @Test
    fun aReservationRefusedForACopyOnTheShelfCountsTheShelfAgainAndSaysWhy(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 0)
        val vm = track(TitleViewModel(h.repo, "t1", nowMs = { 0L }))
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()

        // A copy came back while the page was open: the server refuses the reservation.
        s.bodies["/api/titles/t1"] = 200 to title(available = 1)
        s.bodies["/api/reservations"] = 409 to """{"type":"about:blank","title":"t","status":409,"code":"COPY_AVAILABLE"}"""
        vm.reserve()
        val after = vm.state.await { !it.busy && it.error != null }
        assertEquals(1, (after.title as Load.Ready).value.copiesAvailable, "the count is asked again: the button turns off")
        assertEquals(uiText(shelftap.android.R.string.err_copy_available), after.error)
        assertTrue(!after.reserved)
        assertEquals(2, s.count("/api/titles/t1"))
        viewModels.clearAndJoin()
    }

    @Test
    fun aFailedReAskKeepsThePageAndSaysWhyUnderTheTitle(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t1"] = 200 to title(available = 1)
        val vm = track(TitleViewModel(h.repo, "t1", nowMs = { 0L }))
        vm.state.await { it.title is Load.Ready }
        vm.fetches.awaitIdle()

        s.bodies["/api/titles/t1"] = 500 to """{"type":"about:blank","title":"t","status":500,"code":"INTERNAL"}"""
        vm.refresh(pulled = true)
        val failed = vm.state.await { it.error != null }
        assertEquals(1, (failed.title as Load.Ready).value.copiesAvailable)
        vm.fetches.awaitIdle()

        s.bodies["/api/titles/t1"] = 200 to title(available = 1)
        vm.refresh(pulled = true)
        vm.state.await { it.error == null }
        viewModels.clearAndJoin()
    }

    // --- The catalog list ---

    @Test
    fun aPullShowsABookTheLibraryJustAdded(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles"] = 200 to page(summary("1", "Clean Code"))
        val vm = track(CatalogViewModel(h.repo))
        vm.state.await { it.items.size == 1 && !it.loading }
        vm.awaitIdle()

        s.bodies["/api/titles"] = 200 to page(summary("1", "Clean Code"), summary("2", "Effective Java"))
        s.delayMs["/api/titles"] = 200L
        vm.refresh()
        assertTrue(vm.refreshing.value)
        assertEquals(1, vm.state.value.items.size, "the rows stay while it asks")
        val after = vm.state.await { it.items.size == 2 }
        assertEquals(listOf("Clean Code", "Effective Java"), after.items.map { it.title })
        assertEquals(0, after.page)
        vm.refreshing.await { !it }
        viewModels.clearAndJoin()
    }

    @Test
    fun aFailedPullKeepsTheRowsAndAPullDuringALoadAsksNothing(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles"] = 200 to page(summary("1", "Clean Code"))
        s.delayMs["/api/titles"] = 200L
        val vm = track(CatalogViewModel(h.repo))
        vm.refresh() // the first page is still loading
        vm.state.await { it.items.size == 1 && !it.loading }
        vm.awaitIdle()
        assertEquals(1, s.count("/api/titles"))

        s.delayMs.clear()
        s.bodies["/api/titles"] = 500 to """{"type":"about:blank","title":"t","status":500,"code":"INTERNAL"}"""
        vm.refresh()
        val failed = vm.state.await { it.error != null }
        assertEquals(1, failed.items.size)
        vm.refreshing.await { !it }
        viewModels.clearAndJoin()
    }

    // --- The book page and the list agree ---

    @Test
    fun aFreshAnswerOnTheBookPageAlsoChangesItsRowInTheListWithoutAPull(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        val row = """{"titleId":"t1","isbn":"9780134685991","title":"Effective Java","authors":["Joshua Bloch"],"subjects":["Java"],"coverUrl":null,"copiesAvailable":1}"""
        s.bodies["/api/titles"] = 200 to page(row, summary("2", "Clean Code"))
        val list = track(CatalogViewModel(h.repo))
        list.state.await { it.items.size == 2 && !it.loading }

        // Someone borrows the last copy; the member opens the book and pulls on its page.
        s.bodies["/api/titles/t1"] = 200 to title(available = 0, cover = "https://covers.example/effective-java.jpg")
        val page = track(TitleViewModel(h.repo, "t1", nowMs = { 0L }))
        page.state.await { (it.title as? Load.Ready)?.value?.copiesAvailable == 0 }

        val after = list.state.await { it.items.first().copiesAvailable == 0 }
        assertEquals("https://covers.example/effective-java.jpg", after.items.first().coverUrl)
        assertEquals("Clean Code", after.items[1].title, "the other rows are left as they were")
        assertEquals(1, s.count("/api/titles"), "the list did not ask the server again")
        viewModels.clearAndJoin()
    }

    // --- The list reads its first page again when it is stale ---

    @Test
    fun aLoanOnThisPhoneMakesTheListReadAgainTheNextTimeItIsShown(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles"] = 200 to page(summary("1", "Clean Code"))
        val list = track(CatalogViewModel(h.repo, nowMs = { 0L }))
        list.state.await { it.items.size == 1 && !it.loading }
        list.awaitIdle()
        list.refreshIfStale() // shown again at once: nothing changed, nothing asked
        assertEquals(1, s.count("/api/titles"))

        s.bodies["/api/loans"] = 201 to """{"loanId":"l1","copyId":"c1","titleId":"1","title":"Clean Code","barcode":"SHELF-0001","outAt":"2026-12-16T00:00:00Z","dueAt":"2026-12-30T00:00:00Z","returnedAt":null,"renewals":0,"renewable":true}"""
        runBlocking { h.repo.checkout("00000000000104E0") }
        s.bodies["/api/titles"] = 200 to page(summary("1", "Clean Code").replace("\"copiesAvailable\":1", "\"copiesAvailable\":0"))
        list.refreshIfStale()
        list.state.await { it.items.single().copiesAvailable == 0 }
        list.awaitIdle()
        assertEquals(2, s.count("/api/titles"))

        list.refreshIfStale() // the mark is used once
        assertEquals(2, s.count("/api/titles"))
        viewModels.clearAndJoin()
    }

    @Test
    fun aMinuteOldFirstPageIsReadAgainButNotOnceTheMemberScrolledFurther(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        val now = AtomicLong(0)
        val first = (1..20).map { summary("$it", "Book $it") }
        s.bodies["/api/titles"] = 200 to """{"items":[${first.joinToString(",")}],"page":0,"size":20,"total":25}"""
        val list = track(CatalogViewModel(h.repo, nowMs = now::get))
        list.state.await { it.items.size == 20 && !it.loading }
        list.awaitIdle()

        now.set(CatalogViewModel.STALE_MS - 1)
        list.refreshIfStale()
        assertEquals(1, s.count("/api/titles"), "younger than a minute: not asked")

        now.set(CatalogViewModel.STALE_MS)
        list.refreshIfStale() // a loan at the desk may have changed the copies left
        // The answer is the same page, so the state does not change: wait on the request count instead.
        val until = System.currentTimeMillis() + 5_000
        while (s.count("/api/titles") < 2 || list.busy) {
            check(System.currentTimeMillis() < until) { "the stale first page was not read again" }
            Thread.sleep(5)
        }

        // The member scrolls to the second page; a minute later the list is not pulled back to the top.
        s.bodies["/api/titles"] = 200 to """{"items":[${(21..25).joinToString(",") { summary("$it", "Book $it") }}],"page":1,"size":20,"total":25}"""
        list.loadMore()
        list.state.await { it.items.size == 25 && !it.loading }
        list.awaitIdle()
        now.addAndGet(CatalogViewModel.STALE_MS * 2)
        list.refreshIfStale()
        assertEquals(3, s.count("/api/titles"))
        assertEquals(25, list.state.value.items.size)
        viewModels.clearAndJoin()
    }
}
