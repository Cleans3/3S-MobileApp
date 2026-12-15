package shelftap.android.ui

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import shelftap.android.session.SessionState

/** Download my data and erase my account: the calls, the step-up retry and what happens on this device. */
@OptIn(ExperimentalCoroutinesApi::class)
class MyDataViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun MyDataViewModel.await(what: (MyDataViewModel.UiState) -> Boolean) = runBlocking { withTimeout(5_000) { state.first(what) } }

    @Test
    fun theExportIsFetchedAndHandedToTheWriter(): Unit = ApiHarness().use { h ->
        h.enqueue(200, """{"member":{"email":"an@x.vn"}}""")
        val vm = MyDataViewModel(h.repo, h.session)
        var written: ByteArray? = null
        vm.export { written = it }
        vm.await { it.saved }
        assertEquals("""{"member":{"email":"an@x.vn"}}""", String(assertNotNull(written)))
        val request = h.server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/me/export", request.url.encodedPath)
    }

    @Test
    fun anOldLoginIsAskedForThePasswordAndTheExportRunsAgain(): Unit = ApiHarness().use { h ->
        h.enqueueProblem(403, "STEP_UP_REQUIRED")
        val vm = MyDataViewModel(h.repo, h.session)
        var written: ByteArray? = null
        vm.export { written = it }
        vm.await { it.needsPassword }
        assertNull(written)

        h.enqueue(200, "{}")
        vm.stepUpDone()
        vm.await { it.saved }
        assertEquals("{}", String(assertNotNull(written)))
        assertEquals(2, h.server.requestCount)
    }

    @Test
    fun erasingSendsThePasswordAndSignsThisDeviceOut(): Unit = ApiHarness().use { h ->
        h.enqueue(204)
        val vm = MyDataViewModel(h.repo, h.session)
        vm.erase("my long password phrase")
        h.session.state.let { runBlocking { withTimeout(5_000) { it.first { s -> s is SessionState.LoggedOut } } } }
        val request = h.server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/me/erasure", request.url.encodedPath)
        assertTrue(request.body!!.utf8().contains(""""password":"my long password phrase""""))
        assertEquals(SessionState.LoggedOut(null), h.session.state.value)
    }

    @Test
    fun anAccountWithOpenItemsStaysAndTheMemberIsTold(): Unit = ApiHarness().use { h ->
        h.enqueueProblem(409, "ACCOUNT_HAS_OPEN_ITEMS")
        val vm = MyDataViewModel(h.repo, h.session)
        vm.erase("my long password phrase")
        val state = vm.await { it.error != null && !it.busy }
        assertFalse(h.session.state.value is SessionState.LoggedOut, "nothing was signed out")
        assertNotNull(state.error)
    }

    @Test
    fun aWrongPasswordIsShownAndNothingIsErased(): Unit = ApiHarness().use { h ->
        h.enqueueProblem(401, "INVALID_CREDENTIALS")
        val vm = MyDataViewModel(h.repo, h.session)
        vm.erase("wrong")
        vm.await { it.error != null && !it.busy }
        assertFalse(h.session.state.value is SessionState.LoggedOut)
    }
}
