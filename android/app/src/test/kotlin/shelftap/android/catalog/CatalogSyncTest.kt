package shelftap.android.catalog

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import org.junit.After
import org.junit.Test
import shelftap.android.api.ApiException
import shelftap.android.api.CatalogApi
import shelftap.android.api.CatalogEntry
import shelftap.android.api.Net

/** The download of the catalog copy against API.md "Catalog snapshot": chunks, 304, a catalog that changes mid-way, failures. */
class CatalogSyncTest {
    private val server = MockWebServer().apply { start() }
    private val baseUrl = server.url("/")
    private val api = Net.retrofit(Net.baseClient(baseUrl, emptyList(), listOf(ConnectionSpec.CLEARTEXT)), baseUrl).create(CatalogApi::class.java)
    private val store = ListStore()
    private val sync = CatalogSync(api, store, Dispatchers.Unconfined)

    @After
    fun close() = server.close()

    @Test
    fun everyChunkIsFetchedThenSwappedInWithItsVersion(): Unit = runBlocking {
        enqueue(200, chunk("v1", next = "b", "a", "b"))
        enqueue(200, chunk("v1", next = null, "c"))
        assertTrue(sync.run())
        assertEquals(listOf("a", "b", "c"), store.live.map { it.titleId })
        assertEquals("v1", store.version())
        val first = server.takeRequest()
        assertEquals("/api/catalog", first.url.encodedPath)
        assertNull(first.headers["If-None-Match"], "nothing on the phone yet")
        assertNull(first.url.queryParameter("after"))
        assertEquals("5000", first.url.queryParameter("size"))
        assertEquals("b", server.takeRequest().url.queryParameter("after"))
    }

    @Test
    fun anUpToDateCopyGetsA304AndStaysAsItIs(): Unit = runBlocking {
        store.beginStaging(); store.stage(listOf(entry("old"))); store.commit("v1")
        enqueue(304)
        assertFalse(sync.run())
        assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
        assertEquals(listOf("old"), store.live.map { it.titleId })
    }

    @Test
    fun aCatalogThatChangesDuringTheDownloadIsFetchedAgain(): Unit = runBlocking {
        enqueue(200, chunk("v1", next = "a", "a"))
        enqueue(200, chunk("v2", next = null, "b")) // edited on the server between the two chunks
        enqueue(200, chunk("v2", next = null, "a", "b"))
        assertTrue(sync.run())
        assertEquals("v2", store.version())
        assertEquals(listOf("a", "b"), store.live.map { it.titleId })
    }

    @Test
    fun aFailedDownloadKeepsTheOldCopy(): Unit = runBlocking {
        store.beginStaging(); store.stage(listOf(entry("old"))); store.commit("v0")
        enqueue(200, chunk("v1", next = "a", "a"))
        server.enqueue(MockResponse.Builder().code(503).build())
        val e = assertFailsWith<ApiException.Http> { sync.run() }
        assertEquals(503, e.status)
        assertEquals("v0", store.version())
        assertEquals(listOf("old"), store.live.map { it.titleId })
    }

    @Test
    fun noServerIsANetworkError(): Unit = runBlocking {
        server.close()
        assertFailsWith<ApiException.Network> { sync.run() }
        assertNull(store.version())
    }

    private fun enqueue(code: Int, body: String = "") = server.enqueue(
        MockResponse.Builder().code(code).apply { if (body.isNotEmpty()) addHeader("Content-Type", "application/json").body(body) }.build(),
    )

    private fun chunk(version: String, next: String?, vararg ids: String) =
        """{"version":"$version","items":[${ids.joinToString(",") { """{"titleId":"$it","isbn":"978","title":"T $it","authors":["A"],"subjects":[],"coverUrl":null}""" }}],"next":${next?.let { "\"$it\"" } ?: "null"}}"""

    private fun entry(id: String) = CatalogEntry(id, "978", "T $id")

    private class ListStore : CatalogStore {
        var live = emptyList<CatalogEntry>()
        private var staged = mutableListOf<CatalogEntry>()
        private var version: String? = null
        override fun version() = version
        override fun beginStaging() { staged = mutableListOf() }
        override fun stage(items: List<CatalogEntry>) { staged += items }
        override fun commit(version: String) { live = staged; this.version = version }
    }
}
