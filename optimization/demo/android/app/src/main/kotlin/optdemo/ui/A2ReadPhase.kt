package optdemo.ui

import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import optdemo.Demo

// region:a2-before
@Composable
private fun PageBefore(scroll: ScrollState) {
    val y = scroll.value // đọc trong thân hàm
    hit(BODY)
    Page(scroll) { HeaderImage(Modifier.alpha(1f - y / 600f)) }
}
// endregion:a2-before

// region:a2-layout
@Composable
private fun PageLayout(scroll: ScrollState) {
    hit(BODY)
    Page(scroll) {
        HeaderImage(Modifier.layout { measurable, constraints ->
            val a = 1f - scroll.value / 600f // đọc trong bước đo
            hit(READ)
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0) { alpha = a } }
        })
    }
}
// endregion:a2-layout

// region:a2-after
@Composable
private fun PageAfter(scroll: ScrollState) {
    hit(BODY)
    Page(scroll) {
        HeaderImage(Modifier.graphicsLayer {
            hit(READ)
            alpha = 1f - scroll.value / 600f // đọc trong lambda của lớp vẽ
        })
    }
}
// endregion:a2-after

@Composable
private fun Page(scroll: ScrollState, header: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        header()
        repeat(30) { Text("Dòng mô tả $it", Modifier.padding(16.dp)) }
    }
}

@Composable
private fun HeaderImage(modifier: Modifier) {
    hit(HEADER)
    Box(modifier.then(countPhases).fillMaxWidth().height(240.dp).background(Color(0xFF7E9CD8))) {
        Text("Ảnh sản phẩm", Modifier.padding(24.dp))
    }
}

private const val BODY = 0
private const val HEADER = 1
private const val READ = 2
private const val MEASURE = 3
private const val PLACE = 4
private const val DRAW = 5

/** Bộ đếm là mảng số thường, không phải state, nên bản thân việc đếm không làm Compose chạy lại. */
private val hits = IntArray(6)
private var onHit: ((Int) -> Unit)? = null

private fun hit(phase: Int) {
    hits[phase]++
    onHit?.invoke(phase)
}

private fun IntArray.show() =
    "page_body=${this[BODY]} header_body=${this[HEADER]} measure=${this[MEASURE]} place=${this[PLACE]} draw=${this[DRAW]} lambda_read=${this[READ]}"

/** Tạo một lần ngoài @Composable: lambda tạo mới ở mỗi lần chạy lại sẽ tự gây đo lại và làm sai số đếm. */
private val countPhases = Modifier
    .layout { measurable, constraints ->
        hit(MEASURE)
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            hit(PLACE)
            placeable.place(0, 0)
        }
    }
    .drawBehind { hit(DRAW) }

internal object A2ReadPhase : Demo {
    override val id = "A2"

    @Composable
    override fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit) {
        val scroll = rememberScrollState()
        val window = LocalActivity.current!!.window
        when (variant) {
            "before" -> PageBefore(scroll)
            "layout" -> PageLayout(scroll)
            else -> PageAfter(scroll)
        }
        LaunchedEffect(Unit) {
            awaitFrames(30) // bỏ qua các khung lúc mở màn hình
            log("open ${hits.show()}")
            hits.fill(0)

            val uiMicros = ArrayList<Long>()
            val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
                uiMicros += (m.getMetric(FrameMetrics.ANIMATION_DURATION) + m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                    m.getMetric(FrameMetrics.DRAW_DURATION)) / 1000
            }
            window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            repeat(50) { frame ->
                val before = hits.clone()
                if (frame == 25 && extras["stack"] == "1") {
                    val wanted = if (variant == "before") BODY else READ
                    onHit = { if (it == wanted) { onHit = null; logCallers(variant, log) } }
                }
                scroll.scrollBy(10f)
                awaitFrames(1)
                if (frame in intArrayOf(0, 24, 25)) {
                    log("frame=$frame scroll=${scroll.value} ${IntArray(6) { hits[it] - before[it] }.show()}")
                }
            }
            awaitFrames(3)
            window.removeOnFrameMetricsAvailableListener(listener)
            log("total frames=50 scroll=${scroll.value} ${hits.show()}")
            log("cost ui_thread_us_median=${uiMicros.sorted()[uiMicros.size / 2]} samples=${uiMicros.size}")
            done()
        }
    }
}
