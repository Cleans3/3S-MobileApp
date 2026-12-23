package optdemo.ui

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.take
import optdemo.Demo

internal data class Signals(val sdk: Int, val ramMb: Long, val lowRam: Boolean, val powerSave: Boolean, val animatorScale: Float)

internal enum class Tier { CAO, VUA, NHE }

// region:a3-before
@Composable
private fun MenuBefore(backdrop: GraphicsLayer, modifier: Modifier) =
    BlurredBar(backdrop, modifier) // máy nào cũng làm mờ
// endregion:a3-before

// region:a3-after
@Composable
private fun MenuAfter(backdrop: GraphicsLayer, modifier: Modifier, signals: Signals) =
    if (pickTier(signals) == Tier.CAO) BlurredBar(backdrop, modifier) else FlatBar(modifier)

internal fun pickTier(s: Signals) = when {
    s.sdk < 31 || s.lowRam || s.powerSave || s.animatorScale == 0f -> Tier.NHE
    s.ramMb < 4096 -> Tier.VUA // chỉ làm mờ sau menu và hộp thoại, không làm mờ khi cuộn
    else -> Tier.CAO
}
// endregion:a3-after

// region:a3-signals
private fun readSignals(context: Context): Signals {
    val activity = context.getSystemService(ActivityManager::class.java)
    val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
    return Signals(
        sdk = Build.VERSION.SDK_INT,
        ramMb = memory.totalMem shr 20,
        lowRam = activity.isLowRamDevice,
        powerSave = context.getSystemService(PowerManager::class.java).isPowerSaveMode,
        animatorScale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f),
    )
}

/** Đọc lại tín hiệu mỗi khi hệ thống báo đổi, nên mức hiệu ứng đổi ngay lúc app đang mở. */
@Composable
private fun rememberSignals(): Signals {
    val context = LocalContext.current
    var signals by remember { mutableStateOf(readSignals(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { signals = readSignals(context) }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { signals = readSignals(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose {
            context.unregisterReceiver(receiver)
            context.contentResolver.unregisterContentObserver(observer)
        }
    }
    return signals
}
// endregion:a3-signals

// region:a3-blur
/** Vẽ lại phần danh sách nằm dưới thanh menu rồi cho GPU làm mờ. */
@Composable
private fun BlurredBar(backdrop: GraphicsLayer, modifier: Modifier) {
    var bar by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .onSizeChanged { bar = it }
            .graphicsLayer {
                renderEffect = BlurEffect(24.dp.toPx(), 24.dp.toPx())
                clip = true
            }
            .drawBehind { translate(top = (bar.height - backdrop.size.height).toFloat()) { drawLayer(backdrop) } }
    )
}
// endregion:a3-blur

@Composable
private fun FlatBar(modifier: Modifier) = Box(modifier.background(Color(0xFFF2F2F2)))

@Composable
private fun Screen(list: LazyListState, menu: @Composable (GraphicsLayer, Modifier) -> Unit) {
    val backdrop = rememberGraphicsLayer()
    val products = remember { List(1000) { Product(it, "Áo thun mẫu $it", "199.000 đ") } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().drawWithContent {
                backdrop.record { this@drawWithContent.drawContent() }
                drawLayer(backdrop)
            },
            state = list,
        ) { items(products, key = { it.id }) { ProductRow(it) } }
        menu(backdrop, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp))
    }
}

/** step=watch: in mức hiệu ứng mỗi khi tín hiệu đổi, đủ số lần trong extra "changes" thì dừng. step=cost: cuộn 130 khung. */
internal object A3EffectTier : Demo {
    override val id = "A3"

    @Composable
    override fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit) {
        val signals = rememberSignals()
        val list = rememberLazyListState()
        Screen(list) { backdrop, modifier ->
            if (variant == "before") MenuBefore(backdrop, modifier) else MenuAfter(backdrop, modifier, signals)
        }

        if (extras["step"] == "watch") {
            val current by rememberUpdatedState(signals)
            LaunchedEffect(Unit) {
                for (s in listOf(
                    Signals(36, 8192, false, false, 1f), Signals(36, 3072, false, false, 1f), Signals(30, 8192, false, false, 1f),
                    Signals(36, 8192, true, false, 1f), Signals(36, 8192, false, true, 1f), Signals(36, 8192, false, false, 0f),
                )) log("rule ${show(s)}")
                snapshotFlow { current }.take(1 + extras.getValue("changes").toInt()).collect { log("live ${show(it)}") }
                done()
            }
        } else {
            LaunchedEffect(Unit) {
                awaitFrames(30)
                log("bar=${if (variant == "before" || pickTier(signals) == Tier.CAO) "blur" else "flat"}")
                repeat(130) { awaitFrames(1); list.scrollBy(12f) }
                done()
            }
        }
    }
}

private fun show(s: Signals) =
    "sdk=${s.sdk} ram_mb=${s.ramMb} low_ram=${s.lowRam} power_save=${s.powerSave} animator_scale=${s.animatorScale} tier=${pickTier(s)}"
