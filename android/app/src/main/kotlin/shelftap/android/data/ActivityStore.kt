package shelftap.android.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * When the member last used the app, in wall-clock time, so the idle limit survives the process being killed. The in-memory
 * InactivityTracker uses a monotonic clock that restarts with the process; this is the only thing a new process can ask.
 * One number, on this phone only, never sent anywhere.
 */
class ActivityStore(
    private val store: DataStore<Preferences>,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    /** Records that the last interaction was [idleMs] ago. */
    suspend fun save(idleMs: Long) {
        val at = wallClock() - idleMs
        store.edit { it[KEY] = at }
    }

    /** Time since the last saved interaction, or null if none was saved yet. A saved time in the future (the clock was set back) counts as idle for ever. */
    suspend fun idleMs(): Long? {
        val at = store.data.first()[KEY] ?: return null
        val idle = wallClock() - at
        return if (idle < 0) Long.MAX_VALUE / 4 else idle
    }

    private companion object {
        val KEY = longPreferencesKey("last_active_wall_ms")
    }
}
