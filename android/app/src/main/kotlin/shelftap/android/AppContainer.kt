package shelftap.android

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import shelftap.android.api.AuthApi
import shelftap.android.api.CatalogApi
import shelftap.android.catalog.CatalogSync
import shelftap.android.catalog.OfflineCatalog
import shelftap.android.api.Net
import shelftap.android.api.ShelfTapApi
import shelftap.android.data.ActivityStore
import shelftap.android.data.DeviceIdStore
import shelftap.android.data.RecommendPrefs
import shelftap.android.data.Repository
import shelftap.android.data.RepositoryRecommendSource
import shelftap.android.data.ThemeStore
import shelftap.android.data.TrustedAccountStore
import shelftap.android.security.IntegrityChecker
import shelftap.android.security.KeystoreRefreshTokenVault
import shelftap.android.security.keystoreAesKey
import shelftap.android.recommend.RecommendationService
import shelftap.android.reminder.AndroidReminderAlarms
import shelftap.android.reminder.AndroidReservationReadyScheduler
import shelftap.android.reminder.ReminderPrefs
import shelftap.android.reminder.ReminderService
import shelftap.android.reminder.ReservationReadyMonitor
import shelftap.android.reminder.ReservationReadyNotification
import shelftap.android.reminder.SessionCue
import shelftap.android.reminder.notificationsAllowed
import shelftap.android.security.RefreshTokenVault
import shelftap.android.session.InactivityTracker
import shelftap.android.session.SessionManager
import shelftap.android.update.AndroidApkInstaller
import shelftap.android.update.ApkDownloader
import shelftap.android.update.DataStoreUpdatePrefs
import shelftap.android.update.UpdateChecker
import shelftap.android.update.UpdateManager

/** Hand-wired dependencies; one instance per process. */
class AppContainer(private val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val baseUrl = BuildConfig.API_BASE_URL.toHttpUrl()

    private val dataStore = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("shelftap") }
    val vault: RefreshTokenVault = KeystoreRefreshTokenVault(dataStore)
    val inactivity = InactivityTracker(BuildConfig.INACTIVITY_LIMIT_MS, android.os.SystemClock::elapsedRealtime)
    val integrity = IntegrityChecker(context)
    val themeStore = ThemeStore(dataStore)
    val recommendPrefs = RecommendPrefs(dataStore)
    val reminderPrefs = ReminderPrefs(dataStore)
    val activity = ActivityStore(dataStore)

    private val deviceIds = DeviceIdStore(dataStore)
    private val deviceId by lazy { runBlocking { deviceIds.get() } } // read once, on an OkHttp thread

    /** The accounts the CCCD login offers (their CAN, sealed by a Keystore key). */
    val trusted = TrustedAccountStore(dataStore, { keystoreAesKey("shelftap.trusted.v1") }, context.resources.getInteger(R.integer.max_trusted_accounts))

    val baseClient = Net.baseClient(baseUrl, BuildConfig.API_PINS.split(',').filter { it.isNotBlank() }, deviceId = { deviceId })
    val session = SessionManager(
        authApi = Net.retrofit(baseClient, baseUrl).create(AuthApi::class.java),
        vault = vault,
        deviceIds = deviceIds,
        integrity = integrity,
        onSignedIn = inactivity::touch,
        deviceName = { android.os.Build.MODEL },
        trusted = trusted,
    )
    val repository = Repository(
        Net.retrofit(Net.authedClient(baseClient, session), baseUrl).create(ShelfTapApi::class.java),
        session,
    )

    /** The catalog on the phone for searching offline, and the sync that fills it (public data, fetched without the token). */
    val offlineCatalog by lazy { OfflineCatalog(context) }
    val catalogSync by lazy { CatalogSync(Net.retrofit(baseClient, baseUrl).create(CatalogApi::class.java), offlineCatalog) }

    /**
     * The suggestions for the signed-in member (computed on the phone, kept in memory, dropped when the session ends). Built on first use,
     * from whatever repository the container holds then.
     */
    val recommender: RecommendationService by lazy {
        RecommendationService(RepositoryRecommendSource(repository), recommendPrefs.useHistory).also { service ->
            service.bind(appScope, session.state.map { it is shelftap.android.session.SessionState.Active })
        }
    }

    /**
     * The due-date reminders of the signed-in member: worked out on the phone from the loans, set as alarms of the phone, dropped when the
     * setting goes off, when Android stops allowing notifications and when the session ends. Built on first use.
     */
    val reminders: ReminderService by lazy {
        ReminderService(reminderPrefs, AndroidReminderAlarms(context.applicationContext), repository::loans, { notificationsAllowed(context) }).also { service ->
            service.bind(appScope, session.state.map { state ->
                when (state) {
                    is shelftap.android.session.SessionState.Active -> SessionCue.ACTIVE
                    // Signed out by the member, by the server (token reused) or by a lock key that no longer works: no reminder may outlive it.
                    // A timeout or an expired session is the same member on the same phone, so their alarms stay.
                    is shelftap.android.session.SessionState.LoggedOut ->
                        if (state.reason == null || state.reason == shelftap.android.session.LogoutReason.TOKEN_REUSED ||
                            state.reason == shelftap.android.session.LogoutReason.LOCK_KEY_INVALIDATED) SessionCue.ENDED else SessionCue.PAUSED
                    else -> SessionCue.PAUSED
                }
            })
        }
    }

    /** Periodic reservation-ready checks while signed in and enabled; drops notified IDs once no longer READY or on sign-out. */
    val reservationMonitor: ReservationReadyMonitor by lazy {
        ReservationReadyMonitor(
            store = reminderPrefs,
            scheduler = AndroidReservationReadyScheduler(context.applicationContext),
            fetchReservations = repository::reservations,
            canNotify = { notificationsAllowed(context) },
            notifier = { reservation ->
                ReservationReadyNotification.show(
                    context.applicationContext,
                    reservation,
                    hideTitles = reminderPrefs.hideTitles.first(),
                )
            },
        ).also { monitor ->
            monitor.bind(appScope, session.state.map { state ->
                when (state) {
                    is shelftap.android.session.SessionState.Active -> SessionCue.ACTIVE
                    is shelftap.android.session.SessionState.LoggedOut ->
                        if (state.reason == null || state.reason == shelftap.android.session.LogoutReason.TOKEN_REUSED ||
                            state.reason == shelftap.android.session.LogoutReason.LOCK_KEY_INVALIDATED) SessionCue.ENDED else SessionCue.PAUSED
                    else -> SessionCue.PAUSED
                }
            })
        }
    }

    /** A subject picked on a book's page: the catalog takes it as its search the next time it is on screen, then clears it. */
    val subjectSearch = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    val updateManager: UpdateManager by lazy {
        val downloadClient = baseClient.newBuilder()
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
            .build()
        UpdateManager(
            checker = UpdateChecker(baseClient, baseUrl, BuildConfig.VERSION_CODE),
            downloader = ApkDownloader(downloadClient, context.cacheDir),
            installer = AndroidApkInstaller(context.applicationContext),
            prefs = DataStoreUpdatePrefs(dataStore),
            autoCheckEnabled = !BuildConfig.DEBUG && BuildConfig.BUILD_TYPE == "release",
            scope = appScope,
        )
    }
}
