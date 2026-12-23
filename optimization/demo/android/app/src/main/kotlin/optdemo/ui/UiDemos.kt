package optdemo.ui

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import optdemo.Demo

val uiDemos: List<Demo> = listOf(Ping, A1LazyList, A2ReadPhase, A3EffectTier)

/** Kiểm tra đường đi script -> app -> logcat, dùng trước khi chạy các demo thật. */
private object Ping : Demo {
    override val id = "PING"

    @Composable
    override fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit) {
        Text("ping")
        LaunchedEffect(Unit) {
            log("variant=$variant sdk=${Build.VERSION.SDK_INT} device=${Build.MODEL}")
            done()
        }
    }
}
