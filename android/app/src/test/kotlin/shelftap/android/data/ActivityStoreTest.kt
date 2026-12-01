package shelftap.android.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test

/** The wall-clock record of the last interaction that a new process reads (JVM DataStore, same code as on the phone). */
class ActivityStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File.createTempFile("activity", ".preferences_pb").also { it.delete() }
    private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
    private var wall = 1_000_000L
    private val store = ActivityStore(dataStore) { wall }

    @After
    fun tearDown() {
        scope.cancel()
        file.delete()
    }

    @Test
    fun nothingSavedMeansNoAnswer() = runBlocking {
        assertNull(store.idleMs(), "a fresh install or an upgrade has no history to hold against the member")
    }

    @Test
    fun theIdleTimeIsTheWallClockSinceTheSavedInteraction() = runBlocking {
        store.save(idleMs = 5_000) // the last touch was 5 s before it was saved
        wall += 60_000
        assertEquals(65_000, store.idleMs())
    }

    @Test
    fun aNewStoreOnTheSameFileSeesTheSavedTime() = runBlocking {
        store.save(0)
        wall += 400_000 // the process was dead for 400 s
        val afterRestart = ActivityStore(dataStore) { wall }
        assertEquals(400_000, afterRestart.idleMs())
    }

    @Test
    fun aClockSetBackCountsAsIdleForEver() = runBlocking {
        store.save(0)
        wall -= 3_600_000 // someone moved the phone's clock back to dodge the limit
        assertTrue(store.idleMs()!! > 86_400_000L * 365)
    }
}
