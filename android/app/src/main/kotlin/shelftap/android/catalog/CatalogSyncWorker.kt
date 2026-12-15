package shelftap.android.catalog

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import shelftap.android.ShelfTapApp
import shelftap.android.api.ApiException

/** Runs [CatalogSync] in the background; retried with backoff when the network or the server fails. */
class CatalogSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        (applicationContext as ShelfTapApp).container.catalogSync.run()
        Result.success()
    } catch (e: ApiException) {
        val passing = e is ApiException.Network || (e is ApiException.Http && (e.status >= 500 || e.status == 429))
        if (passing) Result.retry() else Result.failure()
    }

    companion object {
        /**
         * A check at every start, on any network (a 304 with no body when nothing changed, so the first copy arrives soon after
         * install), and a daily one on an unmetered network while the battery is not low.
         */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniqueWork(
                "catalog-sync-start", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<CatalogSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
            wm.enqueueUniquePeriodicWork(
                "catalog-sync-daily", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CatalogSyncWorker>(1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                    .build(),
            )
        }
    }
}
