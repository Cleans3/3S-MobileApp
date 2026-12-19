package shelftap.android.measure

import android.graphics.BitmapFactory
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import shelftap.android.AppContainer
import shelftap.android.MainActivity
import shelftap.android.R
import shelftap.android.ShelfTapApp
import shelftap.android.api.Page
import shelftap.android.api.ShelfTapApi
import shelftap.android.api.TitleSummary
import shelftap.android.data.Repository
import shelftap.android.session.SessionManager
import shelftap.android.uiaudit.AuditData
import shelftap.android.uiaudit.AuditVault
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Measurements for the course report (chapter 3), on the app's own code: one line per figure in logcat, tag REPORTMEASURE.
 * Run on a device: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=shelftap.android.measure.ReportMeasureTest`.
 */
@RunWith(AndroidJUnit4::class)
class ReportMeasureTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun report(key: String, value: String) = Log.i(TAG, "$key $value")

    /** The cover photo (androidTest assets, see NOTICE.md) copied to a file, as a downloaded cover would be. */
    private fun photo(): File = File(context.cacheDir, "measure-onitsuka.jpg").also { f ->
        if (!f.exists()) instrumentation.context.assets.open("measure/onitsuka-4288.jpg").use { i -> f.outputStream().use { i.copyTo(it) } }
    }

    /** B1: the bytes one decoded cover holds, at full size and at the size of the slot it is drawn in (through the app's image loader). */
    @Test
    fun b1DecodeAtSlotSize() {
        val file = photo()
        val density = context.resources.displayMetrics.density
        report("b1.file", "bytes=${file.length()} density=$density")
        repeat(3) { round ->
            Runtime.getRuntime().gc(); SystemClock.sleep(300)
            val before = Debug.getNativeHeapAllocatedSize()
            val t0 = SystemClock.elapsedRealtimeNanos()
            val full = BitmapFactory.decodeFile(file.path)
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            val native = Debug.getNativeHeapAllocatedSize() - before
            report("b1.full", "round=$round size=${full.width}x${full.height} bytes=${full.allocationByteCount} nativeDelta=$native ms=${"%.1f".format(ms)}")
            full.recycle()
        }
        val loader = SingletonImageLoader.get(context)
        // The app's row slot (CoverSize.row 48 × 72 dp), its book page (120 × 180 dp) and the 512 × 384 px grid cell of the report's example.
        val slots = listOf("row" to Pair((48 * density).roundToInt(), (72 * density).roundToInt()),
            "detail" to Pair((120 * density).roundToInt(), (180 * density).roundToInt()), "grid512" to Pair(512, 384))
        for ((name, wh) in slots) repeat(3) { round ->
            val request = ImageRequest.Builder(context).data(file).size(wh.first, wh.second).scale(Scale.FILL)
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).allowHardware(false).build()
            val t0 = SystemClock.elapsedRealtimeNanos()
            val result = runBlocking { loader.execute(request) } as SuccessResult
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            val bitmap = (result.image as BitmapImage).bitmap
            report("b1.$name", "round=$round slot=${wh.first}x${wh.second} size=${bitmap.width}x${bitmap.height} bytes=${bitmap.allocationByteCount} ms=${"%.1f".format(ms)}")
        }
    }

    /** D2: how many searches reach the API when a member types "ao thun" (7 keys), at a typing speed below and above the 300 ms pause. */
    @Test
    fun d2DebounceQueries() {
        val app = context.applicationContext as ShelfTapApp
        val api = CountingApi(AuditData.ApiFake)
        val session = installFakes(app.container, api)
        runBlocking { session.restore() }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(context.getString(R.string.welcome_guest))
            runBlocking { session.login(AuditData.EMAIL, "audit-only") }
            waitFor(context.getString(R.string.catalog_theme))
            compose.mainClock.autoAdvance = false
            for (gap in listOf(120L, 200L, 400L)) repeat(3) { round ->
                val field = compose.onAllNodes(hasSetTextAction()).onFirst()
                field.performTextClearance()
                compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); SystemClock.sleep(500)
                api.searches.set(0); api.queries.clear()
                // One keystroke = the field's text grows by one character (a replacement keeps the cursor out of the way).
                for (n in 1..QUERY.length) {
                    field.performTextReplacement(QUERY.take(n))
                    compose.mainClock.advanceTimeBy(gap)
                }
                compose.mainClock.advanceTimeBy(1_000); compose.waitForIdle(); SystemClock.sleep(800)
                val fields = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
                report("d2.gap$gap", "round=$round keys=${QUERY.length} searches=${api.searches.get()} queries=${api.queries} fields=$fields")
            }
            compose.mainClock.autoAdvance = true
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(15_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** The same fakes as the UI audit (session over a fake auth API, repository over [AuditData]), with the API counted. */
    private fun installFakes(container: AppContainer, api: ShelfTapApi): SessionManager {
        val vault = AuditVault()
        val session = SessionManager(AuditData.AuthApiFake, vault, { "device-measure" }, { "ok" })
        set(container, "vault", vault)
        set(container, "session", session)
        set(container, "repository", Repository(api, session))
        return session
    }

    private fun set(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name).run { isAccessible = true; set(target, value) }

    /** Counts the searches (a query that is not blank) that reach the API. */
    private class CountingApi(private val inner: ShelfTapApi) : ShelfTapApi by inner {
        val searches = AtomicInteger()
        val queries = java.util.concurrent.CopyOnWriteArrayList<String>()
        override suspend fun titles(q: String, page: Int, size: Int): Page<TitleSummary> {
            queries.add(q)
            if (q.isNotBlank()) searches.incrementAndGet()
            return inner.titles(q, page, size)
        }
    }

    private companion object {
        const val TAG = "REPORTMEASURE"
        const val QUERY = "ao thun"
    }
}
