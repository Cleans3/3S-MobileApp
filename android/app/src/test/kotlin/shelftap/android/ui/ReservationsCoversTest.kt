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
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.api.ApiHarness

@OptIn(ExperimentalCoroutinesApi::class)
class ReservationsCoversTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun resolvesCoversFromSeenTitlesOfflineCatalogAndRemoteTitle(): Unit = ApiHarness().use { h ->
        val s = PathServer(h)
        s.bodies["/api/titles/t-seen"] = 200 to """{"titleId":"t-seen","isbn":"1","title":"Seen","authors":[],"subjects":[],"coverUrl":"https://covers.example/seen.jpg","copiesAvailable":1,"copiesTotal":1}"""
        s.bodies["/api/titles/t-remote"] = 200 to """{"titleId":"t-remote","isbn":"2","title":"Remote","authors":[],"subjects":[],"coverUrl":"https://covers.example/remote.jpg","copiesAvailable":0,"copiesTotal":1}"""
        s.bodies["/api/me/reservations"] = 200 to """[
            {"reservationId":"r1","titleId":"t-seen","title":"Seen","placedAt":"2026-12-15T00:00:00Z","status":"WAITING"},
            {"reservationId":"r2","titleId":"t-offline","title":"Offline","placedAt":"2026-12-15T00:00:00Z","status":"READY"},
            {"reservationId":"r3","titleId":"t-remote","title":"Remote","placedAt":"2026-12-15T00:00:00Z","status":"WAITING"}
        ]"""
        runBlocking { h.repo.title("t-seen") }
        assertEquals(1, s.count("/api/titles/t-seen"))

        val vm = ReservationsViewModel(h.repo) { missing ->
            assertTrue("t-offline" in missing)
            assertTrue("t-seen" !in missing)
            mapOf("t-offline" to "https://covers.example/offline.jpg")
        }
        val covers = runBlocking { withTimeout(5_000) { vm.covers.first { it.size == 3 } } }
        assertEquals("https://covers.example/seen.jpg", covers["t-seen"])
        assertEquals("https://covers.example/offline.jpg", covers["t-offline"])
        assertEquals("https://covers.example/remote.jpg", covers["t-remote"])
        assertEquals(1, s.count("/api/titles/t-seen"), "seen title cover reused without refetching")
        assertEquals(1, s.count("/api/titles/t-remote"), "missing title fetched once")
    }
}
