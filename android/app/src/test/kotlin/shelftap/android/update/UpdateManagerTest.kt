package shelftap.android.update

import android.content.Intent
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import okio.Buffer
import org.junit.After
import org.junit.Test
import shelftap.android.api.Net
import shelftap.android.update.ApkDownloader.Companion.toHex

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateManagerTest {
    private val server = MockWebServer().apply { start() }
    private val baseUrl = server.url("/")
    private val client = Net.baseClient(baseUrl, emptyList(), listOf(ConnectionSpec.CLEARTEXT))
    private val cacheDir: File = Files.createTempDirectory("shelftap-mgr-test").toFile()

    @After
    fun tearDown() {
        server.close()
        cacheDir.deleteRecursively()
    }

    private class FakePrefs : UpdatePrefs {
        var last: Long? = null
        override suspend fun lastCheckedMs(): Long? = last
        override suspend fun setLastCheckedMs(timestampMs: Long) {
            last = timestampMs
        }
    }

    private class FakeInstaller(var allowed: Boolean = true) : ApkInstallerGateway {
        val installed = mutableListOf<File>()
        override fun canRequestPackageInstalls(): Boolean = allowed
        override fun manageUnknownSourcesIntent(): Intent = Intent("fake.settings")
        override fun install(apkFile: File) {
            installed += apkFile
        }
    }

    private fun versionJson(
        versionCode: Int = 57,
        minVersionCode: Int = 0,
        sha256: String = "0".repeat(64),
    ) = """
        {"versionCode":$versionCode,"versionName":"0.1.$versionCode","sha256":"$sha256","url":"/download/shelftap.apk","minVersionCode":$minVersionCode}
    """.trimIndent()

    @Test
    fun autoCheckRespectsSixHourThrottle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var now = 1_000_000L
        server.enqueue(MockResponse.Builder().code(200).body(versionJson(versionCode = 1)).build())
        server.enqueue(MockResponse.Builder().code(200).body(versionJson(versionCode = 1)).build())

        val manager = UpdateManager(
            checker = UpdateChecker(client, baseUrl, currentVersionCode = 1, dispatcher),
            downloader = ApkDownloader(client, cacheDir, dispatcher),
            installer = FakeInstaller(),
            prefs = FakePrefs(),
            autoCheckEnabled = true,
            scope = scope,
            io = dispatcher,
            clock = { now },
        )

        manager.onAppStart()
        scope.advanceUntilIdle()
        assertEquals(1, server.requestCount)

        now += UpdateManager.CHECK_INTERVAL_MS - 1_000L
        manager.onAppResumed()
        scope.advanceUntilIdle()
        assertEquals(1, server.requestCount)

        now += 2_000L
        manager.onAppResumed()
        scope.advanceUntilIdle()
        assertEquals(2, server.requestCount)
    }

    @Test
    fun autoCheckDisabledInDebugDoesNotHitServer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val manager = UpdateManager(
            checker = UpdateChecker(client, baseUrl, currentVersionCode = 1, dispatcher),
            downloader = ApkDownloader(client, cacheDir, dispatcher),
            installer = FakeInstaller(),
            prefs = FakePrefs(),
            autoCheckEnabled = false,
            scope = scope,
            io = dispatcher,
        )

        manager.onAppStart()
        manager.onAppResumed()
        scope.advanceUntilIdle()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun forcedUpdateCannotBeDismissed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        server.enqueue(MockResponse.Builder().code(200).body(versionJson(versionCode = 10, minVersionCode = 5)).build())

        val manager = UpdateManager(
            checker = UpdateChecker(client, baseUrl, currentVersionCode = 2, dispatcher),
            downloader = ApkDownloader(client, cacheDir, dispatcher),
            installer = FakeInstaller(),
            prefs = FakePrefs(),
            autoCheckEnabled = true,
            scope = scope,
            io = dispatcher,
        )

        manager.onAppStart()
        scope.advanceUntilIdle()
        assertTrue(manager.state.value.promptVisible)
        assertTrue(manager.state.value.available!!.forced)

        manager.dismissPrompt()
        assertTrue(manager.state.value.promptVisible)
    }

    @Test
    fun unknownSourcesPermissionFlowResumesDownloadAndInstallOnReturn() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val apkBytes = "apk-binary".encodeToByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(apkBytes).toHex()
        server.enqueue(MockResponse.Builder().code(200).body(versionJson(versionCode = 10, sha256 = sha)).build())
        server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(apkBytes)).build())

        val installer = FakeInstaller(allowed = false)
        val manager = UpdateManager(
            checker = UpdateChecker(client, baseUrl, currentVersionCode = 2, dispatcher),
            downloader = ApkDownloader(client, cacheDir, dispatcher),
            installer = installer,
            prefs = FakePrefs(),
            autoCheckEnabled = false,
            scope = scope,
            io = dispatcher,
        )

        manager.checkNow()
        scope.advanceUntilIdle()
        assertTrue(manager.state.value.promptVisible)

        manager.startUpdate()
        assertIs<UpdatePhase.NeedsInstallPermission>(manager.state.value.phase)
        assertTrue(installer.installed.isEmpty())

        installer.allowed = true
        manager.onAppResumed()
        scope.advanceUntilIdle()

        assertIs<UpdatePhase.Installing>(manager.state.value.phase)
        assertEquals(1, installer.installed.size)
        assertFalse(manager.state.value.available!!.forced)
    }
}
