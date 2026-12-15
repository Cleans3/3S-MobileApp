package shelftap.android.reminder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import shelftap.android.api.Reservation
import shelftap.android.api.ReservationStatus

/** Deduplication, pruning of non-READY IDs, toggle gating, and login/logout scheduling for ready-reservation alerts. */
class ReservationReadyMonitorTest {
    private class FakeStore(enabled: Boolean = true) : ReservationReadyStore {
        val enabledFlow = MutableStateFlow(enabled)
        var ids: Set<String> = emptySet()
        override val readyEnabled get() = enabledFlow
        override suspend fun notifiedReadyIds() = ids
        override suspend fun setNotifiedReadyIds(ids: Set<String>) { this.ids = ids }
    }

    private class FakeScheduler : ReservationReadyScheduler {
        var scheduledCount = 0
        var cancelledCount = 0
        override fun schedule() { scheduledCount++ }
        override fun cancel() { cancelledCount++ }
    }

    private fun res(id: String, status: ReservationStatus, title: String = "Book $id") =
        Reservation(id, "t-$id", title, "2026-12-01T00:00:00Z", if (status == ReservationStatus.READY) "2026-12-10T00:00:00Z" else null, status)

    @Test
    fun eachReadyReservationIsNotifiedOnceAcrossPolls() = runBlocking {
        val store = FakeStore()
        val scheduler = FakeScheduler()
        val notified = mutableListOf<String>()
        var current = listOf(
            res("r1", ReservationStatus.WAITING),
            res("r2", ReservationStatus.READY),
        )
        val monitor = ReservationReadyMonitor(store, scheduler, { current }, { true }) { notified += it.reservationId }

        val first = monitor.checkOnce()
        assertEquals(listOf("r2"), first.map { it.reservationId })
        assertEquals(listOf("r2"), notified)
        assertEquals(setOf("r2"), store.ids)

        // Repeated poll with same READY reservation does not fire again.
        val second = monitor.checkOnce()
        assertTrue(second.isEmpty())
        assertEquals(listOf("r2"), notified)

        // New READY reservation notifies only the new one.
        current = listOf(
            res("r1", ReservationStatus.READY),
            res("r2", ReservationStatus.READY),
        )
        val third = monitor.checkOnce()
        assertEquals(listOf("r1"), third.map { it.reservationId })
        assertEquals(listOf("r2", "r1"), notified)
        assertEquals(setOf("r1", "r2"), store.ids)
    }

    @Test
    fun dropsIdsThatAreNoLongerReady() = runBlocking {
        val store = FakeStore()
        val scheduler = FakeScheduler()
        val notified = mutableListOf<String>()
        var current = listOf(
            res("r1", ReservationStatus.READY),
            res("r2", ReservationStatus.READY),
        )
        val monitor = ReservationReadyMonitor(store, scheduler, { current }, { true }) { notified += it.reservationId }

        monitor.checkOnce()
        assertEquals(setOf("r1", "r2"), store.ids)

        // r1 fulfilled and r2 expired/cancelled -> both pruned from stored notified IDs.
        current = listOf(
            res("r1", ReservationStatus.FULFILLED),
            res("r2", ReservationStatus.EXPIRED),
        )
        val after = monitor.checkOnce()
        assertTrue(after.isEmpty())
        assertTrue(store.ids.isEmpty())
        assertEquals(listOf("r1", "r2"), notified)
    }

    @Test
    fun doesNotNotifyWhenDisabledOrPermissionDenied() = runBlocking {
        val store = FakeStore(enabled = false)
        val scheduler = FakeScheduler()
        val notified = mutableListOf<String>()
        val current = listOf(res("r1", ReservationStatus.READY))
        val monitorOff = ReservationReadyMonitor(store, scheduler, { current }, { true }) { notified += it.reservationId }

        assertTrue(monitorOff.checkOnce().isEmpty())
        assertTrue(notified.isEmpty())
        assertTrue(store.ids.isEmpty())

        store.enabledFlow.value = true
        val monitorDenied = ReservationReadyMonitor(store, scheduler, { current }, { false }) { notified += it.reservationId }
        assertTrue(monitorDenied.checkOnce().isEmpty())
        assertTrue(notified.isEmpty())
        assertTrue(store.ids.isEmpty())
    }

    @Test
    fun bindSchedulesOnActiveAndCancelsAndClearsOnEnded() = runBlocking {
        val store = FakeStore(enabled = true)
        store.ids = setOf("r-old")
        val scheduler = FakeScheduler()
        val monitor = ReservationReadyMonitor(store, scheduler, { emptyList() }, { true }) {}
        val cue = MutableStateFlow(SessionCue.PAUSED)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        monitor.bind(scope, cue)

        assertEquals(0, scheduler.scheduledCount)
        cue.value = SessionCue.ACTIVE
        assertEquals(1, scheduler.scheduledCount)

        cue.value = SessionCue.PAUSED
        assertEquals(0, scheduler.cancelledCount)

        cue.value = SessionCue.ENDED
        assertEquals(1, scheduler.cancelledCount)
        assertTrue(store.ids.isEmpty())

        scope.coroutineContext[Job]?.cancel()
        Unit
    }
}
