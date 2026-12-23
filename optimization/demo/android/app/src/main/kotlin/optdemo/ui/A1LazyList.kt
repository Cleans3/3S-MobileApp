package optdemo.ui

import android.os.Debug
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import optdemo.Demo

internal data class Product(val id: Int, val title: String, val price: String)

private fun product(id: Int) = Product(id, "Áo thun mẫu $id", "${99 + id % 200}.000 đ")

// region:a1-before
@Composable
private fun ProductsBefore(products: List<Product>, scroll: ScrollState) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        for (p in products) ProductRow(p)
    }
}
// endregion:a1-before

// region:a1-after
@Composable
private fun ProductsAfter(products: List<Product>, list: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        items(products, key = { it.id }) { ProductRow(it) }
    }
}
// endregion:a1-after

// region:a1-nokey
@Composable
private fun ProductsNoKey(products: List<Product>, list: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        items(products) { ProductRow(it) }
    }
}
// endregion:a1-nokey

// region:a1-row
/** Hàng dùng chung cho mọi biến thể. [bornWith] là state của riêng hàng, nhớ mã sản phẩm lúc hàng được tạo. */
@Composable
internal fun ProductRow(p: Product) {
    val bornWith = remember { p.id }
    RowTrace.composed(p.id, bornWith)
    DisposableEffect(Unit) { onDispose { RowTrace.disposed(bornWith) } }
    Row(Modifier.then(TraceElement(p.id)).fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(Color(0xFF7E9CD8), RoundedCornerShape(8.dp)))
        Column(Modifier.padding(start = 12.dp)) {
            Text(p.title, style = MaterialTheme.typography.bodyLarge)
            Text(p.price, style = MaterialTheme.typography.bodySmall)
        }
    }
}
// endregion:a1-row

/** Sổ ghi sự kiện. Biến thường, không phải state của Compose, nên việc ghi không gây chạy lại giao diện. */
private object RowTrace {
    val composedIds = ArrayList<Int>()
    val stateOf = HashMap<Int, Int>() // mã sản phẩm -> state mà hàng của nó đang giữ
    var nodes = 0
    var frame = 0
    var live: ((String) -> Unit)? = null // null = chỉ đếm, không in từng sự kiện
    var stacks = false
    private val stackShown = HashSet<String>()

    fun composed(id: Int, bornWith: Int) {
        composedIds += id
        stateOf[id] = bornWith
        val print = live ?: return
        if (!stacks) return print("frame=$frame compose row=$id")
        val calls = Throwable().stackTrace
        val via = when {
            calls.any { "Prefetch" in it.className } -> "prefetch"
            calls.any { it.className.endsWith("LazyListMeasuredItemProvider") } -> "measure"
            else -> "recompose"
        }
        print("frame=$frame compose row=$id via=$via")
        if (stackShown.add(via)) logCallers(via, print)
    }

    fun disposed(id: Int) = live?.invoke("frame=$frame dispose row=$id") ?: Unit
}

/** Đánh số từng node giao diện: Compose gọi create khi tạo node mới, gọi update khi dùng lại node cũ cho hàng khác. */
private data class TraceElement(val row: Int) : ModifierNodeElement<TraceNode>() {
    override fun create() = TraceNode(++RowTrace.nodes, row).also { RowTrace.live?.invoke("frame=${RowTrace.frame} node=${it.number} new row=$row") }
    override fun update(node: TraceNode) {
        RowTrace.live?.invoke("frame=${RowTrace.frame} node=${node.number} reuse row=${node.row}->$row")
        node.row = row
    }
}

private class TraceNode(val number: Int, var row: Int) : Modifier.Node()

private fun heapKb(): Long {
    repeat(2) { Runtime.getRuntime().gc() }
    return Runtime.getRuntime().run { totalMemory() - freeMemory() } / 1024
}

/** step=open: mở màn hình. step=scroll: cuộn từng khung. step=insert: chèn một hàng lên đầu. */
internal object A1LazyList : Demo {
    override val id = "A1"

    @Composable
    override fun Content(variant: String, extras: Map<String, String>, log: (String) -> Unit, done: () -> Unit) {
        val rows = extras["n"]?.toInt() ?: 1000
        val step = extras["step"] ?: "open"
        val view = LocalView.current
        var products by remember { mutableStateOf(List(rows, ::product)) }
        val heapBefore = remember { heapKb() }
        val nativeBefore = remember { Debug.getNativeHeapAllocatedSize() / 1024 }
        val start = remember {
            RowTrace.stacks = extras["stack"] == "1"
            if (step == "scroll") RowTrace.live = log
            System.nanoTime()
        }
        val scroll = rememberScrollState()
        val list = rememberLazyListState()

        when (variant) {
            "before" -> ProductsBefore(products, scroll)
            "nokey" -> ProductsNoKey(products, list)
            else -> ProductsAfter(products, list)
        }

        LaunchedEffect(Unit) {
            val firstFrameMs = (view.awaitFrameCommit() - start) / 1_000_000
            val ids = RowTrace.composedIds.toList()
            log("open rows=$rows composed=${ids.size} first=${ids.min()} last=${ids.max()} nodes=${RowTrace.nodes}")
            log("cost first_frame_ms=$firstFrameMs heap_kb=${heapKb() - heapBefore} native_kb=${Debug.getNativeHeapAllocatedSize() / 1024 - nativeBefore}")
            log("visible ${list.layoutInfo.visibleItemsInfo.map { it.index }}")
            when (step) {
                "scroll" -> {
                    repeat(30) {
                        awaitFrames(1)
                        RowTrace.frame++
                        if (variant == "before") scroll.scrollBy(40f) else list.scrollBy(40f)
                    }
                    awaitFrames(3)
                    log("scrolled px=${30 * 40} composed_total=${RowTrace.composedIds.size} nodes_total=${RowTrace.nodes}")
                }
                "insert" -> {
                    RowTrace.composedIds.clear()
                    RowTrace.live = log
                    products = listOf(product(-1)) + products
                    awaitFrames(5)
                    log("inserted rerun=${RowTrace.composedIds.size} ids=${RowTrace.composedIds} first_visible_index=${list.firstVisibleItemIndex}")
                    list.scrollToItem(0)
                    awaitFrames(5)
                    log("scrolled_to_top rerun=${RowTrace.composedIds.size} ids=${RowTrace.composedIds}")
                    for (item in list.layoutInfo.visibleItemsInfo.take(4)) {
                        val shown = products[item.index].id
                        log("position=${item.index} product=$shown state_born_with=${RowTrace.stateOf[shown]}")
                    }
                }
            }
            done()
        }
    }
}
