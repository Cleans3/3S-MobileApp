package shelftap.android.reminder

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import shelftap.android.ShelfTapApp
import shelftap.android.api.ApiException
import shelftap.android.api.Reservation
import shelftap.android.api.ReservationStatus
import shelftap.android.session.SessionState

/** Persisted reservation-ready notification state, abstracted for JVM unit tests. */
interface ReservationReadyStore {
    val readyEnabled: Flow<Boolean>
    suspend fun notifiedReadyIds(): Set<String>
    suspend fun setNotifiedReadyIds(ids: Set<String>)

    /** Kept apart from the ready ids: a hold already announced as READY is announced again once its copy is on the holds shelf. */
    suspend fun notifiedStagedIds(): Set<String>
    suspend fun setNotifiedStagedIds(ids: Set<String>)
}

/** WorkManager scheduler abstraction so binding/login tests run without Android WorkManager. */
interface ReservationReadyScheduler {
    fun schedule()
    fun cancel()
}

/** Notification sink abstraction for [ReservationReadyMonitor]. */
fun interface ReservationNotifier {
    suspend fun notify(reservation: Reservation)
}

/**
 * Tracks which `READY` reservations have already been notified, schedules periodic background checks while signed in
 * and enabled, and drops IDs that are no longer `READY` so stale state never accumulates.
 *
 * A queued hold is announced when a copy is held for it, and again when the copy reaches the holds shelf. A shelf hold is
 * placed by a member who saw the book on the shelf, so it is announced only when staged.
 */
class ReservationReadyMonitor(
    private val store: ReservationReadyStore,
    private val scheduler: ReservationReadyScheduler,
    private val fetchReservations: suspend () -> List<Reservation>,
    private val canNotify: () -> Boolean,
    private val notifier: ReservationNotifier,
) {
    private val lock = Mutex()

    /**
     * Fetches reservations and notifies each `READY` one that is newly held or newly on the holds shelf, once for both.
     * Always prunes IDs that are no longer `READY`. Returns newly notified reservations.
     */
    suspend fun checkOnce(): List<Reservation> = lock.withLock {
        if (!store.readyEnabled.first() || !canNotify()) return@withLock emptyList()
        val reservations = fetchReservations()
        val ready = reservations.filter { it.status == ReservationStatus.READY }
        val readyIds = ready.map { it.reservationId }.toSet()
        val previouslyNotified = store.notifiedReadyIds()
        val previouslyStaged = store.notifiedStagedIds()
        val toNotify = ready.filter {
            (!it.fromShelf && it.reservationId !in previouslyNotified) || (it.onHoldsShelf && it.reservationId !in previouslyStaged)
        }
        toNotify.forEach { notifier.notify(it) }
        if (readyIds != previouslyNotified) store.setNotifiedReadyIds(readyIds)
        val stagedIds = ready.filter { it.onHoldsShelf }.map { it.reservationId }.toSet()
        if (stagedIds != previouslyStaged) store.setNotifiedStagedIds(stagedIds)
        toNotify
    }

    /** Schedules periodic polling when signed in + enabled, cancels on toggle-off or sign-out (clearing stored IDs). */
    fun bind(scope: CoroutineScope, session: Flow<SessionCue>) {
        combine(session, store.readyEnabled) { cue, enabled ->
            when {
                cue == SessionCue.ENDED -> Action.END_SESSION // the ids are the member's: cleared even with the setting off
                !enabled -> Action.CANCEL
                cue == SessionCue.ACTIVE -> Action.SCHEDULE
                else -> Action.NONE
            }
        }
            .distinctUntilChanged()
            .onEach { action ->
                when (action) {
                    Action.SCHEDULE -> if (canNotify()) scheduler.schedule() else scheduler.cancel()
                    Action.CANCEL -> scheduler.cancel()
                    Action.END_SESSION -> {
                        scheduler.cancel()
                        lock.withLock {
                            store.setNotifiedReadyIds(emptySet())
                            store.setNotifiedStagedIds(emptySet())
                        }
                    }
                    Action.NONE -> Unit
                }
            }
            .launchIn(scope)
    }

    private enum class Action { SCHEDULE, CANCEL, END_SESSION, NONE }
}

/** WorkManager scheduler: 15-minute periodic check requiring network connectivity. */
class AndroidReservationReadyScheduler(private val context: Context) : ReservationReadyScheduler {
    override fun schedule() {
        val work = PeriodicWorkRequestBuilder<ReservationReadyWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            work,
        )
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "reservation-ready-poll"
        private const val INTERVAL_MINUTES = 15L
    }
}

/** Periodic worker checking `/api/me/reservations` for newly `READY` holds while the member is signed in. */
class ReservationReadyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ShelfTapApp).container
        // Wait for cold-start session restoration so a background wakeup does not observe Loading and skip.
        val sessionState = container.session.state.first { it !is SessionState.Loading }
        if (sessionState !is SessionState.Active) return Result.success()
        return try {
            container.reservationMonitor.checkOnce()
            Result.success()
        } catch (e: ApiException) {
            val transient = e is ApiException.Network || (e is ApiException.Http && (e.status >= 500 || e.status == 429))
            if (transient) Result.retry() else Result.success()
        }
    }
}
