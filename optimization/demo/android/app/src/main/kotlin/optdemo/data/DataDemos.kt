package optdemo.data

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import optdemo.Demo

/** Demo không có giao diện để xem: chạy kịch bản một lần, bằng chứng nằm trong logcat. */
class ScriptDemo(
    override val id: String,
    private val script: suspend (Context, variant: String, log: (String) -> Unit) -> Unit,
) : Demo {
    @Composable
    override fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit) {
        val context = LocalContext.current
        LaunchedEffect(Unit) {
            script(context, variant, log)
            done()
        }
        Text("$id $variant")
    }
}

val dataDemos: List<Demo> = listOf(
    ScriptDemo("B1", ::decodeSize),
    ScriptDemo("B2", ::boundedCache),
    ScriptDemo("D2", ::debounceSearch),
    ScriptDemo("E1", ::keystoreAndPinning),
    ScriptDemo("E2", ::refreshRotation),
)
