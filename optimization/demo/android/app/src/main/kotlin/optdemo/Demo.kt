package optdemo

import androidx.compose.runtime.Composable

/** Một kỹ thuật cần chứng minh. Gọi [log] cho mỗi dữ kiện, gọi [done] đúng một lần khi kịch bản xong. */
interface Demo {
    val id: String

    @Composable
    fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit)
}
