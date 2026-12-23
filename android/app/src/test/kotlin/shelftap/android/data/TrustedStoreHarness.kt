package shelftap.android.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import shelftap.android.security.AesGcm

/** The real store on a real JVM DataStore file, with a software key in place of the Keystore's and a clock the test moves. */
class TrustedStoreHarness(max: Int = 3) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File.createTempFile("trusted", ".preferences_pb").also { it.delete() }
    val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
    val key = AesGcm.key(AesGcm.newKeyBytes())
    var wall = 1_000_000L
    val store = TrustedAccountStore(dataStore, { key }, max) { wall }

    override fun close() {
        scope.cancel()
        file.delete()
    }
}
