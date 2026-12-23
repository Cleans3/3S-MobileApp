package optdemo.ui

import android.view.View
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Chờ hệ thống vẽ xong [count] khung hình. */
internal suspend fun awaitFrames(count: Int) = repeat(count) { withFrameNanos {} }

/** Chờ khung hình kế tiếp được giao cho màn hình, trả về thời điểm đó (System.nanoTime). */
internal suspend fun View.awaitFrameCommit(): Long = suspendCancellableCoroutine { cont ->
    viewTreeObserver.registerFrameCommitCallback { cont.resume(System.nanoTime()) }
    invalidate()
}

/** Ghi chuỗi hàm đang gọi tới đây, hàm gần nhất trước. Chỉ đọc được tên ở bản noR8. */
internal fun logCallers(tag: String, log: (String) -> Unit) =
    Throwable().stackTrace.forEachIndexed { i, f -> log("stack=$tag #$i ${f.className}.${f.methodName}") }
