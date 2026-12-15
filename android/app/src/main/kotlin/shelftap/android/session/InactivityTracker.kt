package shelftap.android.session

/** Monotonic idle clock for auto-logout. Time keeps running while the app is stopped. */
class InactivityTracker(private val limitMs: Long, private val clock: () -> Long) {
    @Volatile
    private var lastInteraction = clock()

    fun touch() {
        lastInteraction = clock()
    }

    fun expired(): Boolean = clock() - lastInteraction >= limitMs

    fun remainingMs(): Long = (limitMs - (clock() - lastInteraction)).coerceAtLeast(0)

    /** Time since the last interaction. */
    fun idleMs(): Long = clock() - lastInteraction

    /** A new process learns how long the app was idle before it was killed (see ActivityStore). */
    fun restoreIdle(idleMs: Long) {
        lastInteraction = clock() - idleMs
    }
}
