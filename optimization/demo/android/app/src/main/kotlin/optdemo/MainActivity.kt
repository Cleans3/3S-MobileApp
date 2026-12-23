package optdemo

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import optdemo.data.dataDemos
import optdemo.ui.uiDemos

/** adb shell am start -W -S -n optdemo.app/optdemo.MainActivity --es demo A1 --es variant before */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log: (String) -> Unit = { Log.i("OPTDEMO", it) }

        // App chết giữa chừng thì script vẫn nhận được dòng kết thúc thay vì chờ hết giờ.
        val systemHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            log("FAIL ${e.javaClass.name}: ${e.message?.lineSequence()?.first()}")
            systemHandler?.uncaughtException(thread, e)
        }

        val extras = intent.extras?.let { b -> b.keySet().mapNotNull { k -> b.getString(k)?.let { k to it } }.toMap() }.orEmpty()
        val demo = (uiDemos + dataDemos).find { it.id == extras["demo"] }
        if (demo == null) {
            log("FAIL unknown demo ${extras["demo"]}")
            return
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    demo.Content(extras["variant"] ?: "after", extras, log) { log("DONE") }
                }
            }
        }
    }
}
