package shelftap.android.ui

/**
 * Cover addresses that failed to load, so a card scrolling back into view does not start a request that can only fail again (measured
 * on the phone, where the development data points at the emulator's 10.0.2.2). Bounded twice: an address is held back only for
 * [retryAfterMs], so a cover that failed while the network dropped for a moment loads again later in the same run, and at most
 * [capacity] addresses are kept (the oldest goes first). Safe to call from any thread.
 */
class FailedCovers(
    private val capacity: Int = 256,
    private val retryAfterMs: Long = 60_000,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val failedAt = LinkedHashMap<String, Long>()

    /** True while [url] failed less than [retryAfterMs] ago. */
    fun isHeldBack(url: String): Boolean = synchronized(failedAt) {
        val at = failedAt[url] ?: return false
        if (clock() - at < retryAfterMs) return true
        failedAt.remove(url)
        false
    }

    fun failed(url: String) = synchronized(failedAt) {
        failedAt.remove(url) // re-inserted last, so a fresh failure is the last to be dropped
        failedAt[url] = clock()
        while (failedAt.size > capacity) failedAt.remove(failedAt.keys.first())
    }

    /** How many addresses are held, for tests. */
    fun size(): Int = synchronized(failedAt) { failedAt.size }
}
