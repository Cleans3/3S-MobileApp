package shelftap.android

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.launch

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
            // A locked vault waits for the biometric; the idle time before the restart is not held against the unlock.
            if (container.session.state.value is shelftap.android.session.SessionState.Locked) container.inactivity.touch()
        }
    }

    /** Covers load through the same pinned, TLS-only client as the API, minus the bearer token. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.baseClient })) }
            .build()
}
