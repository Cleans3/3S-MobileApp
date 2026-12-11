package shelftap.android

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import shelftap.android.api.Net
import shelftap.android.catalog.CatalogSyncWorker
import shelftap.android.session.SignedOutCleanup

class ShelfTapApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch {
            // The idle timer lives in the process, which the system or the member can end. Read how long the app was idle
            // before that, so a restart does not hand out a fresh 5 minutes (and a session without a prompt).
            val idle = container.activity.idleMs()
            if (idle != null) container.inactivity.restoreIdle(idle)
            container.session.restore(idleExpired = idle != null && idle >= BuildConfig.INACTIVITY_LIMIT_MS)
        }
        container.reminders // starts following the session and the setting
        container.reservationMonitor // schedules reservation-ready checks on login when enabled
        CatalogSyncWorker.schedule(this)
        container.updateManager.onAppStart()
        SignedOutCleanup(::clearCovers).bind(container.appScope, container.session.state)
    }

    /** Drops every cached cover, in memory and on disk: a member's loans and reading history show covers. */
    private suspend fun clearCovers() {
        val loader = SingletonImageLoader.get(this)
        loader.memoryCache?.clear()
        withContext(Dispatchers.IO) { loader.diskCache?.clear() }
    }

    /** Covers load through the same pinned, TLS-only client as the API, minus the bearer token, plus redirects (Net.imageClient). */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Net.imageClient(container.baseClient) })) }
            .build()
}
