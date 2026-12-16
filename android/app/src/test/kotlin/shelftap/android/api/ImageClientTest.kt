package shelftap.android.api

import kotlin.test.assertEquals
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import okhttp3.Request
import org.junit.After
import org.junit.Test

/** Covers behind a redirect (Open Library to archive.org) load; the API client still refuses redirects. */
class ImageClientTest {
    private val server = MockWebServer().apply { start() }
    private val base = Net.baseClient(server.url("/"), emptyList(), listOf(ConnectionSpec.CLEARTEXT))

    @After
    fun tearDown() = server.close()

    private fun redirectThenImage() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/cover.jpg").toString()).build())
        server.enqueue(MockResponse.Builder().code(200).body("jpeg").build())
    }

    private fun get(c: okhttp3.OkHttpClient) = c.newCall(Request.Builder().url(server.url("/b/isbn/1-M.jpg")).build()).execute().use { it.code }

    @Test
    fun theImageClientFollowsARedirectToTheCover() {
        redirectThenImage()
        assertEquals(200, get(Net.imageClient(base)))
    }

    @Test
    fun theApiClientStillRefusesRedirects() {
        redirectThenImage()
        assertEquals(302, get(base))
    }
}
