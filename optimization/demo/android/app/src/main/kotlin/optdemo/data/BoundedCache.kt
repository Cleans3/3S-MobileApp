package optdemo.data

import android.app.ActivityManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private interface Cache {
    val entries: Int
    fun get(key: String): ByteArray?
    fun put(key: String, value: ByteArray)
    fun onSignOut()
}

// region:b2-before
private class UnboundedCache : Cache {
    private val map = HashMap<String, ByteArray>()
    override val entries get() = map.size

    override fun get(key: String) = map[key]
    override fun put(key: String, value: ByteArray) { map[key] = value }
    override fun onSignOut() {} // chỉ xóa phiên đăng nhập, không ai nhớ tới cache
}
// endregion:b2-before

// region:b2-after
private class BoundedCache(maxBytes: Int, private val ttlMs: Long, onEvict: (String) -> Unit = {}) : Cache {
    private class Entry(val value: ByteArray, val storedAt: Long)

    private val lru = object : LruCache<String, Entry>(maxBytes) {
        override fun sizeOf(key: String, entry: Entry) = entry.value.size
        override fun entryRemoved(evicted: Boolean, key: String, old: Entry, new: Entry?) {
            if (evicted) onEvict(key)
        }
    }
    override val entries get() = lru.snapshot().size

    override fun get(key: String): ByteArray? {
        val entry = lru.get(key) ?: return null
        if (SystemClock.elapsedRealtime() - entry.storedAt <= ttlMs) return entry.value
        lru.remove(key) // hết hạn: coi như không có, nơi gọi sẽ tải lại
        return null
    }
    override fun put(key: String, value: ByteArray) {
        lru.put(key, Entry(value, SystemClock.elapsedRealtime()))
    }
    override fun onSignOut() = lru.evictAll()

    fun bytes() = lru.size()
    fun keysOldestFirst() = lru.snapshot().keys.toList()
}

/** Công thức của Android: developer.android.com/topic/performance/memory/bitmaps */
private fun cacheLimit(context: Context, log: (String) -> Unit): Int {
    val window = windowBounds(context)
    val memory = context.getSystemService(ActivityManager::class.java)
    val heapPercent = if (memory.isLowRamDevice) 12 else 20
    val twoWindows = 2L * window.width() * window.height() * 4 // ARGB_8888: 4 byte mỗi điểm ảnh
    val heapShare = memory.memoryClass * 1024L * 1024L * heapPercent / 100
    val limit = minOf(twoWindows, heapShare).toInt()
    log("window_width=${window.width()} window_height=${window.height()} memory_class=${memory.memoryClass} heap_percent=$heapPercent")
    log("two_windows=$twoWindows heap_share=$heapShare chosen_limit=$limit")
    return limit
}
// endregion:b2-after

/** context phải là Activity thì mới ra cỡ cửa sổ hiện tại của app. */
private fun windowBounds(context: Context): Rect {
    val manager = context.getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return manager.currentWindowMetrics.bounds
    @Suppress("DEPRECATION") // Android 10 chưa có currentWindowMetrics
    return Rect().also(manager.defaultDisplay::getRectSize)
}

private const val ITEM = 256 * 1024
private const val INSERTS = 300

private fun heap(): Long {
    Runtime.getRuntime().gc()
    return Runtime.getRuntime().run { totalMemory() - freeMemory() }
}

suspend fun boundedCache(context: Context, variant: String, log: (String) -> Unit) = withContext(Dispatchers.Default) {
    if (variant == "lru") return@withContext evictionOrder(log)

    val limit = if (variant == "before") null else cacheLimit(context, log)
    val cache = if (limit == null) UnboundedCache() else BoundedCache(limit, ttlMs = 60_000)
    log("item_bytes=$ITEM limit_bytes=${limit ?: "none"} heap_max=${Runtime.getRuntime().maxMemory()}")
    val start = heap()
    for (i in 1..INSERTS) {
        cache.put("img-$i", ByteArray(ITEM))
        if (i % 50 == 0) log("inserts=$i entries=${cache.entries} heap_delta=${heap() - start}")
    }

    cache.put("history", "đơn hàng của khách A".toByteArray())
    log("user=A get(history)=${cache.get("history")?.decodeToString()}")
    cache.onSignOut()
    log("sign_out entries=${cache.entries} heap_delta=${heap() - start}")
    log("user=B get(history)=${cache.get("history")?.decodeToString()}")
}

/** Cache chỉ chứa được 4 mục, đủ nhỏ để theo dõi từng bước. */
private suspend fun evictionOrder(log: (String) -> Unit) {
    val evicted = mutableListOf<String>()
    val cache = BoundedCache(maxBytes = 4, ttlMs = 300, onEvict = evicted::add)
    fun state(step: String) {
        log("step=$step oldest_first=${cache.keysOldestFirst()} bytes=${cache.bytes()} evicted=$evicted")
        evicted.clear()
    }
    for (key in listOf("A", "B", "C", "D")) cache.put(key, ByteArray(1))
    state("put(A,B,C,D)")
    cache.get("A")
    state("get(A)")
    cache.put("E", ByteArray(1))
    state("put(E)")
    cache.put("F", ByteArray(2))
    state("put(F,2_bytes)")

    log("ttl_ms=300 age_ms=0 get(F)=${if (cache.get("F") == null) "miss" else "hit"}")
    delay(350)
    log("ttl_ms=300 age_ms>=350 get(F)=${if (cache.get("F") == null) "miss" else "hit"} oldest_first=${cache.keysOldestFirst()}")
}
