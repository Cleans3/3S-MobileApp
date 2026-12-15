package shelftap.android.ui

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
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.api.ApiHarness
import shelftap.android.api.TitleSummary
import shelftap.android.catalog.OfflineCatalog

/** With no connection the catalog search shows the copy saved on the phone; with none saved, the usual "no connection". */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogOfflineFallbackTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun CatalogViewModel.await(what: (CatalogViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    private val saved = TitleSummary("t1", "978", "Dế Mèn phiêu lưu ký", listOf("Tô Hoài"), copiesAvailable = OfflineCatalog.COPIES_UNKNOWN)

    @Test
    fun noConnectionShowsTheCopyOnThePhone(): Unit = ApiHarness().use { h ->
        h.server.close()
        var asked: String? = null
        val vm = CatalogViewModel(h.repo) { q -> asked = q; listOf(saved) }
        vm.search("de men")
        val state = vm.await { !it.loading && it.query == "de men" }
        assertEquals("de men", asked)
        assertTrue(state.fromDevice)
        assertEquals(listOf(saved), state.items)
        assertEquals(null, state.error)
        assertFalse(state.canLoadMore)
    }

    @Test
    fun noConnectionAndNothingSavedIsTheOfflineError(): Unit = ApiHarness().use { h ->
        h.server.close()
        val vm = CatalogViewModel(h.repo) { emptyList() }
        val state = vm.await { !it.loading }
        assertTrue(state.offline)
        assertNotNull(state.error)
        assertFalse(state.fromDevice)
    }

    @Test
    fun aServerErrorIsNotHiddenBehindTheSavedCopy(): Unit = ApiHarness().use { h ->
        h.enqueueProblem(500, "UNKNOWN")
        val vm = CatalogViewModel(h.repo) { listOf(saved) }
        val state = vm.await { !it.loading }
        assertFalse(state.fromDevice)
        assertNotNull(state.error)
    }
}
