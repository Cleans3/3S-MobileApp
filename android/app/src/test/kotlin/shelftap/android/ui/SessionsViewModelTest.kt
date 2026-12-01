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

/** The device list screen's logic: load, end one or all others, and the password step-up that runs the action again. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {
    private val two = """[
        {"sessionId":"s-this","deviceName":"Pixel 7","method":"PWD","createdAt":"2026-12-01T01:00:00Z","lastUsedAt":"2026-12-01T09:00:00Z","current":true},
        {"sessionId":"s-other","deviceName":"Old phone","method":"PWD","createdAt":"2026-11-01T01:00:00Z","lastUsedAt":"2026-11-02T09:00:00Z","current":false}]"""
    private val one = """[{"sessionId":"s-this","deviceName":"Pixel 7","method":"PWD","createdAt":"2026-12-01T01:00:00Z","lastUsedAt":"2026-12-01T09:00:00Z","current":true}]"""

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun SessionsViewModel.await(what: (SessionsViewModel.UiState) -> Boolean) =
        runBlocking { withTimeout(5_000) { state.first(what) } }

    @Test
    fun itLoadsTheList() = ApiHarness().use { h ->
        h.enqueue(200, two)
        val vm = SessionsViewModel(h.repo)
        val state = vm.await { it.items is Load.Ready }
        assertEquals(2, (state.items as Load.Ready).value.size)
    }

    @Test
    fun endingOneRefreshesTheList() = ApiHarness().use { h ->
        h.enqueue(200, two)
        val vm = SessionsViewModel(h.repo)
        vm.await { it.items is Load.Ready }
        h.enqueue(204)
        h.enqueue(200, one)
        vm.end("s-other")
        val state = vm.await { it.items is Load.Ready && (it.items as Load.Ready).value.size == 1 && !it.busy }
        assertFalse(state.needsPassword)
        h.server.takeRequest() // the list
        assertEquals("/api/me/sessions/s-other", h.server.takeRequest().url.encodedPath)
    }

    @Test
    fun aCardSessionIsAskedForThePasswordAndTheActionRunsAgain() = ApiHarness().use { h ->
        h.enqueue(200, two)
        val vm = SessionsViewModel(h.repo)
        vm.await { it.items is Load.Ready }
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.endOthers()
        vm.await { it.needsPassword }

        h.enqueue(204)
        h.enqueue(200, one)
        vm.stepUpDone() // the password dialog succeeded
        val state = vm.await { !it.needsPassword && it.items is Load.Ready && (it.items as Load.Ready).value.size == 1 && !it.busy }
        assertNotNull(state)
        h.server.takeRequest()
        h.server.takeRequest() // the refused delete
        val again = h.server.takeRequest()
        assertEquals("DELETE", again.method)
        assertEquals("/api/me/sessions", again.url.encodedPath)
    }

    @Test
    fun cancellingThePasswordDoesNotRunTheActionAgain() = ApiHarness().use { h ->
        h.enqueue(200, two)
        val vm = SessionsViewModel(h.repo)
        vm.await { it.items is Load.Ready }
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        vm.end("s-other")
        vm.await { it.needsPassword }
        vm.stepUpDismissed()
        vm.stepUpDone() // nothing left to retry
        assertEquals(2, h.server.requestCount, "the list and the refused delete, nothing else")
        assertFalse(vm.state.value.needsPassword)
    }

    @Test
    fun aServerErrorIsShownAndTheListStaysAsItWas() = ApiHarness().use { h ->
        h.enqueue(200, two)
        val vm = SessionsViewModel(h.repo)
        vm.await { it.items is Load.Ready }
        h.enqueueProblem(500, "UNKNOWN")
        vm.end("s-other")
        val state = vm.await { it.error != null && !it.busy }
        assertTrue(state.items is Load.Ready)
        assertEquals(2, (state.items as Load.Ready).value.size)
    }
}
