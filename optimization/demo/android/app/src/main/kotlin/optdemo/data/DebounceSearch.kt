package optdemo.data

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TYPED = "ao thun"

private interface SearchBox {
    fun onKey(text: String)
}

// region:d2-before
private class SearchOnEveryKey(
    private val scope: CoroutineScope,
    private val repo: ProductRepo,
    private val show: (query: String, hits: Int) -> Unit,
) : SearchBox {
    override fun onKey(text: String) {
        scope.launch { show(text, repo.search(text)) }
    }
}
// endregion:d2-before

// region:d2-after
@OptIn(FlowPreview::class)
private class DebouncedSearch(
    scope: CoroutineScope,
    private val repo: ProductRepo,
    private val show: (query: String, hits: Int) -> Unit,
) : SearchBox {
    private val query = MutableStateFlow("")

    init {
        scope.launch {
            query.filter { it.isNotEmpty() }
                .debounce(300)
                .collectLatest { q ->
                    show(q, withContext(Dispatchers.IO) { repo.search(q) })
                }
        }
    }

    override fun onKey(text: String) { query.value = text }
}
// endregion:d2-after

/** Độ trễ nhân tạo, được in ra: từ khóa ngắn khớp nhiều dòng nên trả về chậm hơn. */
private fun latencyMs(query: String) = when (query) {
    "a" -> 900L
    "ao" -> 1_200L
    else -> 150L
}

private class ProductRepo(private val event: (String) -> Unit) {
    private val names = List(20_000) { i -> listOf("ao thun", "ao khoac", "quan jean", "giay the thao")[i % 4] + " mau $i" }

    suspend fun search(query: String): Int {
        event("start query='$query' latency_ms=${latencyMs(query)} thread=${Thread.currentThread().name}")
        try {
            val hits = names.count { query in it }
            delay(latencyMs(query))
            event("result query='$query' hits=$hits")
            return hits
        } catch (e: CancellationException) {
            event("cancel query='$query' cause=${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }
}

/** variant = "before|after" hoặc "before|after-pause": có "-pause" thì người dùng dừng 500 ms sau chữ "ao". */
suspend fun debounceSearch(context: Context, variant: String, log: (String) -> Unit) = coroutineScope {
    val origin = SystemClock.elapsedRealtime()
    val event = { text: String -> log("t=${SystemClock.elapsedRealtime() - origin} $text") }
    var screen = ""
    val show = { query: String, hits: Int ->
        screen = query
        event("show query='$query' hits=$hits thread=${Thread.currentThread().name}")
    }
    val repo = ProductRepo(event)
    val box = if (variant.startsWith("before")) SearchOnEveryKey(this, repo, show) else DebouncedSearch(this, repo, show)

    for (length in 1..TYPED.length) {
        val text = TYPED.take(length)
        event("key text='$text'")
        box.onKey(text)
        delay(if (variant.endsWith("-pause") && text == "ao") 500 else 120)
    }
    delay(2_000) // đủ lâu để mọi truy vấn còn treo trả về
    log("final typed='$TYPED' screen='$screen'")
    coroutineContext.cancelChildren()
}
