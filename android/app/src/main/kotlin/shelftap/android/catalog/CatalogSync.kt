package shelftap.android.catalog

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import shelftap.android.api.CatalogApi
import shelftap.android.api.CatalogChunk
import shelftap.android.api.CatalogEntry
import shelftap.android.api.LookupResponse
import shelftap.android.api.apiCall

/** Where a sync writes: [OfflineCatalog] in the app. Nothing staged is visible until [commit]. */
interface CatalogStore {
    fun version(): String?
    fun beginStaging()
    fun stage(items: List<CatalogEntry>)
    fun commit(version: String)
}

/** Brings the phone's copy of the catalog up to the server's (API.md "Catalog snapshot"). */
class CatalogSync(private val api: CatalogApi, private val store: CatalogStore, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val lock = Mutex()

    /** True when the copy changed. Throws [shelftap.android.api.ApiException] when the server cannot be reached or refuses; the old copy stays. */
    suspend fun run(): Boolean = lock.withLock {
        repeat(MAX_TRIES) {
            val first = fetch(null, withContext(io) { store.version() }) ?: return@withLock false // 304: up to date
            if (download(first)) return@withLock true
        }
        false // the catalog kept changing under the download; the next run tries again
    }

    /** Public barcode/ISBN lookup (Contract C3). */
    suspend fun lookup(code: String): LookupResponse = apiCall { api.lookup(code) }

    private suspend fun download(first: CatalogChunk): Boolean {
        withContext(io) { store.beginStaging() }
        var chunk = first
        while (true) {
            withContext(io) { store.stage(chunk.items) }
            chunk = fetch(chunk.next ?: break, null) ?: throw IOException("304 on a later chunk")
            if (chunk.version != first.version) return false // changed during the download: start again
        }
        withContext(io) { store.commit(first.version) }
        return true
    }

    /** One chunk, or null for 304 when [known] is still the server's version. */
    private suspend fun fetch(after: String?, known: String?): CatalogChunk? = apiCall {
        val res = api.chunk(after, CHUNK, known?.let { "\"$it\"" })
        when {
            res.code() == 304 -> null
            res.isSuccessful -> res.body() ?: throw IOException("empty catalog chunk")
            else -> throw HttpException(res)
        }
    }

    companion object {
        const val CHUNK = 5000
        private const val MAX_TRIES = 3
    }
}
