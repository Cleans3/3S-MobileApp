package shelftap.android.update

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import org.junit.After
import org.junit.Test
import shelftap.android.api.Net

class UpdateCheckerTest {
    private val server = MockWebServer().apply { start() }
    private val baseUrl = server.url("/")
    private val client = Net.baseClient(baseUrl, emptyList(), listOf(ConnectionSpec.CLEARTEXT))

    @After
    fun tearDown() = server.close()

    private fun validJson(
        versionCode: Int = 57,
        versionName: String = "0.1.57",
        sha256: String = VALID_SHA,
        url: String = "/download/shelftap.apk",
        minVersionCode: Int = 0,
    ) = """
        {
          "versionCode": $versionCode,
          "versionName": "$versionName",
          "sha256": "$sha256",
          "url": "$url",
          "minVersionCode": $minVersionCode,
          "publishedAt": "2026-12-15T13:00:00Z"
        }
    """.trimIndent()

    @Test
    fun newerVersionReturnsAvailableAndRequestsNoCache() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(validJson(versionCode = 57, versionName = "0.1.57")).build())
        val checker = UpdateChecker(client, baseUrl, currentVersionCode = 56)

        val result = checker.check()

        val available = assertIs<UpdateCheckResult.Available>(result)
        assertEquals(57, available.info.versionCode)
        assertEquals("0.1.57", available.info.versionName)
        assertEquals(VALID_SHA, available.info.sha256)
        assertEquals(baseUrl.resolve("/download/shelftap.apk"), available.info.downloadUrl)
        assertFalse(available.info.forced)

        val req = server.takeRequest()
        assertEquals("/download/version.json", req.target)
        assertEquals("no-cache", req.headers["Cache-Control"])
    }

    @Test
    fun sameVersionReturnsUpToDate() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(validJson(versionCode = 57)).build())
        val checker = UpdateChecker(client, baseUrl, currentVersionCode = 57)

        val result = checker.check()

        assertIs<UpdateCheckResult.UpToDate>(result)
    }

    @Test
    fun olderVersionReturnsUpToDate() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body(validJson(versionCode = 55)).build())
        val checker = UpdateChecker(client, baseUrl, currentVersionCode = 57)

        val result = checker.check()

        assertIs<UpdateCheckResult.UpToDate>(result)
    }

    @Test
    fun forcedFlagSetOnlyWhenInstalledBelowMinVersionCode() {
        val checkerBelow = UpdateChecker(client, baseUrl, currentVersionCode = 50)
        val belowResult = assertIs<UpdateCheckResult.Available>(
            checkerBelow.evaluate(validJson(versionCode = 57, minVersionCode = 51)),
        )
        assertTrue(belowResult.info.forced)

        val checkerAtMin = UpdateChecker(client, baseUrl, currentVersionCode = 51)
        val atMinResult = assertIs<UpdateCheckResult.Available>(
            checkerAtMin.evaluate(validJson(versionCode = 57, minVersionCode = 51)),
        )
        assertFalse(atMinResult.info.forced)
    }

    @Test
    fun rejectsAbsoluteUrlsAndOtherHosts() {
        val checker = UpdateChecker(client, baseUrl, currentVersionCode = 1)
        val badUrls = listOf(
            "https://evil.example/shelftap.apk",
            "http://evil.example/shelftap.apk",
            "${baseUrl}download/shelftap.apk",
            "//evil.example/shelftap.apk",
            "download/shelftap.apk",
            "/download\\evil.apk",
            "",
            "   ",
        )
        badUrls.forEach { bad ->
            val result = checker.evaluate(validJson(versionCode = 57, url = bad))
            assertIs<UpdateCheckResult.Invalid>(result, "Expected Invalid for url='$bad'")
        }
    }

    @Test
    fun rejectsBadSha256AndHandlesHttpFailure() = runTest {
        val checker = UpdateChecker(client, baseUrl, currentVersionCode = 1)
        assertIs<UpdateCheckResult.Invalid>(checker.evaluate(validJson(sha256 = "not-hex")))
        assertIs<UpdateCheckResult.Invalid>(checker.evaluate("{broken"))

        server.enqueue(MockResponse.Builder().code(503).build())
        val failed = assertIs<UpdateCheckResult.Failed>(checker.check())
        assertEquals(503, failed.statusCode)
    }

    private companion object {
        const val VALID_SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
