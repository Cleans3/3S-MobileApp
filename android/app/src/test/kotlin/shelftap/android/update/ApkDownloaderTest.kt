package shelftap.android.update

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import okio.Buffer
import org.junit.After
import org.junit.Test
import shelftap.android.api.Net
import shelftap.android.update.ApkDownloader.Companion.toHex

class ApkDownloaderTest {
    private val server = MockWebServer().apply { start() }
    private val baseUrl = server.url("/")
    private val client = Net.baseClient(baseUrl, emptyList(), listOf(ConnectionSpec.CLEARTEXT))
    private val cacheDir: File = Files.createTempDirectory("shelftap-update-test").toFile()

    @After
    fun tearDown() {
        server.close()
        cacheDir.deleteRecursively()
    }

    @Test
    fun downloadsAndVerifiesMatchingSha256() = runTest {
        val payload = ByteArray(100_000) { (it % 251).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload).toHex()
        server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(payload)).build())

        val downloader = ApkDownloader(client, cacheDir)
        val info = UpdateInfo(
            versionCode = 57,
            versionName = "0.1.57",
            sha256 = expectedSha,
            downloadUrl = baseUrl.resolve("/download/shelftap.apk")!!,
            minVersionCode = 0,
            forced = false,
            publishedAt = null,
        )
        val progressUpdates = mutableListOf<Pair<Long, Long>>()
        val result = downloader.downloadAndVerify(info) { downloaded, total ->
            progressUpdates += downloaded to total
        }

        val verified = assertIs<DownloadResult.Verified>(result)
        assertTrue(verified.file.exists())
        assertEquals(downloader.updatesDir(), verified.file.parentFile)
        assertContentEquals(payload, verified.file.readBytes())
        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(payload.size.toLong(), progressUpdates.last().first)
    }

    @Test
    fun shaMismatchDeletesFileAndReturnsError() = runTest {
        val payload = "tampered-apk-bytes".encodeToByteArray()
        val wrongSha = "f".repeat(64)
        server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(payload)).build())

        val downloader = ApkDownloader(client, cacheDir)
        val info = UpdateInfo(
            versionCode = 58,
            versionName = "0.1.58",
            sha256 = wrongSha,
            downloadUrl = baseUrl.resolve("/download/shelftap.apk")!!,
            minVersionCode = 0,
            forced = false,
            publishedAt = null,
        )

        val result = downloader.downloadAndVerify(info)

        assertIs<DownloadResult.ShaMismatch>(result)
        val files = downloader.updatesDir().listFiles().orEmpty()
        assertTrue(files.isEmpty(), "Expected updates dir empty after sha mismatch, found ${files.map { it.name }}")
    }

    @Test
    fun cleanupOldUpdatesDeletesStaleFiles() {
        val downloader = ApkDownloader(client, cacheDir)
        val dir = downloader.updatesDir().apply { mkdirs() }
        val oldApk = File(dir, "shelftap-40.apk").apply { writeText("old") }
        val oldPart = File(dir, "shelftap-41.apk.part").apply { writeText("part") }

        downloader.cleanupOldUpdates()

        assertFalse(oldApk.exists())
        assertFalse(oldPart.exists())
    }
}
