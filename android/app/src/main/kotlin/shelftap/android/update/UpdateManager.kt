package shelftap.android.update

import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface UpdatePrefs {
    suspend fun lastCheckedMs(): Long?
    suspend fun setLastCheckedMs(timestampMs: Long)
}

class DataStoreUpdatePrefs(private val store: DataStore<Preferences>) : UpdatePrefs {
    override suspend fun lastCheckedMs(): Long? = store.data.first()[LAST_CHECKED_MS]

    override suspend fun setLastCheckedMs(timestampMs: Long) {
        store.edit { it[LAST_CHECKED_MS] = timestampMs }
    }

    private companion object {
        val LAST_CHECKED_MS = longPreferencesKey("update_last_checked_ms")
    }
}

sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : UpdatePhase
    data object Installing : UpdatePhase
    data class NeedsInstallPermission(val pendingApk: File? = null) : UpdatePhase
    data class Error(val kind: UpdateError) : UpdatePhase
}

enum class UpdateError {
    DOWNLOAD_FAILED,
    SHA_MISMATCH,
    INSTALL_FAILED,
    INSTALL_CANCELLED,
}

enum class ManualCheckStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    FAILED,
}

data class UpdateUiState(
    val available: UpdateInfo? = null,
    val promptVisible: Boolean = false,
    val phase: UpdatePhase = UpdatePhase.Idle,
    val manualStatus: ManualCheckStatus = ManualCheckStatus.IDLE,
    val pendingConfirmIntent: Intent? = null,
)

/**
 * Coordinates periodic (6 h, release-only) and manual update checks, APK download + SHA-256 verification,
 * unknown-sources permission flow, and [android.content.pm.PackageInstaller] session commit.
 */
class UpdateManager(
    private val checker: UpdateChecker,
    private val downloader: ApkDownloader,
    private val installer: ApkInstallerGateway,
    private val prefs: UpdatePrefs,
    private val autoCheckEnabled: Boolean,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    /** Cleans stale APKs on startup and runs the initial release-only periodic check. */
    fun onAppStart() {
        scope.launch {
            withContext(io) { downloader.cleanupOldUpdates() }
            if (autoCheckEnabled) runCheckIfDue()
        }
    }

    /** Resumes a pending install after returning from unknown-sources settings, or triggers a 6 h due check. */
    fun onAppResumed() {
        val current = _state.value
        if (current.phase is UpdatePhase.NeedsInstallPermission && installer.canRequestPackageInstalls()) {
            val pending = current.phase.pendingApk
            if (pending != null && pending.exists()) {
                commitInstall(pending)
            } else {
                startUpdate()
            }
            return
        }
        if (autoCheckEnabled && !current.promptVisible && current.phase is UpdatePhase.Idle) {
            checkIfDue()
        }
    }

    fun checkIfDue() {
        if (!autoCheckEnabled) return
        if (checkJob?.isActive == true || downloadJob?.isActive == true) return
        scope.launch { runCheckIfDue() }
    }

    fun checkNow() {
        if (checkJob?.isActive == true || downloadJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update { it.copy(manualStatus = ManualCheckStatus.CHECKING) }
            when (val result = checker.check()) {
                is UpdateCheckResult.Available -> {
                    prefs.setLastCheckedMs(clock())
                    _state.update { current ->
                        current.copy(
                            available = result.info,
                            promptVisible = true,
                            phase = if (current.phase is UpdatePhase.Downloading || current.phase is UpdatePhase.Installing) current.phase else UpdatePhase.Idle,
                            manualStatus = ManualCheckStatus.IDLE,
                        )
                    }
                }
                UpdateCheckResult.UpToDate -> {
                    prefs.setLastCheckedMs(clock())
                    _state.update { it.copy(manualStatus = ManualCheckStatus.UP_TO_DATE) }
                }
                is UpdateCheckResult.Invalid, is UpdateCheckResult.Failed -> {
                    _state.update { it.copy(manualStatus = ManualCheckStatus.FAILED) }
                }
            }
        }
    }

    fun clearManualStatus() {
        _state.update {
            if (it.manualStatus == ManualCheckStatus.CHECKING) it else it.copy(manualStatus = ManualCheckStatus.IDLE)
        }
    }

    fun dismissPrompt() {
        val current = _state.value
        if (current.available?.forced == true) return
        downloadJob?.cancel()
        downloadJob = null
        _state.update { it.copy(promptVisible = false, phase = UpdatePhase.Idle) }
    }

    fun startUpdate() {
        val info = _state.value.available ?: return
        if (downloadJob?.isActive == true || _state.value.phase is UpdatePhase.Installing) return

        if (!installer.canRequestPackageInstalls()) {
            _state.update { it.copy(phase = UpdatePhase.NeedsInstallPermission()) }
            return
        }

        downloadJob = scope.launch {
            _state.update { it.copy(phase = UpdatePhase.Downloading(0L, -1L)) }
            when (val result = downloader.downloadAndVerify(info) { downloaded, total ->
                _state.update { state ->
                    if (state.phase is UpdatePhase.Downloading) {
                        state.copy(phase = UpdatePhase.Downloading(downloaded, total))
                    } else {
                        state
                    }
                }
            }) {
                is DownloadResult.Verified -> {
                    if (!installer.canRequestPackageInstalls()) {
                        _state.update { it.copy(phase = UpdatePhase.NeedsInstallPermission(result.file)) }
                    } else {
                        commitInstall(result.file)
                    }
                }
                DownloadResult.ShaMismatch -> {
                    _state.update { it.copy(phase = UpdatePhase.Error(UpdateError.SHA_MISMATCH)) }
                }
                is DownloadResult.Failed -> {
                    _state.update { it.copy(phase = UpdatePhase.Error(UpdateError.DOWNLOAD_FAILED)) }
                }
            }
        }
    }

    fun unknownSourcesIntent(): Intent = installer.manageUnknownSourcesIntent()

    fun consumeConfirmIntent() {
        _state.update { it.copy(pendingConfirmIntent = null) }
    }

    fun onInstallPendingUserAction(confirmIntent: Intent) {
        _state.update { it.copy(pendingConfirmIntent = confirmIntent) }
    }

    fun onInstallSucceeded() {
        _state.update {
            it.copy(
                available = null,
                promptVisible = false,
                phase = UpdatePhase.Idle,
                pendingConfirmIntent = null,
            )
        }
    }

    fun onInstallCancelled() {
        _state.update { it.copy(phase = UpdatePhase.Error(UpdateError.INSTALL_CANCELLED), pendingConfirmIntent = null) }
    }

    fun onInstallFailed() {
        _state.update { it.copy(phase = UpdatePhase.Error(UpdateError.INSTALL_FAILED), pendingConfirmIntent = null) }
    }

    private fun commitInstall(apkFile: File) {
        _state.update { it.copy(phase = UpdatePhase.Installing) }
        scope.launch(io) {
            try {
                installer.install(apkFile)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(phase = UpdatePhase.Error(UpdateError.INSTALL_FAILED)) }
            }
        }
    }

    private suspend fun runCheckIfDue() {
        val current = _state.value
        if (current.promptVisible || current.phase !is UpdatePhase.Idle) return
        val last = prefs.lastCheckedMs()
        val now = clock()
        if (last != null && now - last < CHECK_INTERVAL_MS) return

        when (val result = checker.check()) {
            is UpdateCheckResult.Available -> {
                prefs.setLastCheckedMs(clock())
                _state.update { it.copy(available = result.info, promptVisible = true, phase = UpdatePhase.Idle) }
            }
            UpdateCheckResult.UpToDate -> {
                prefs.setLastCheckedMs(clock())
            }
            is UpdateCheckResult.Invalid, is UpdateCheckResult.Failed -> Unit
        }
    }

    companion object {
        const val CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000L
    }
}
