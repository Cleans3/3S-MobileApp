package shelftap.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FailedCoversTest {
    private var now = 0L
    private val covers = FailedCovers(capacity = 3, retryAfterMs = 60_000, clock = { now })

    @Test fun aFailedCoverIsHeldBackForAWhileThenTriedAgain() {
        covers.failed("a")
        now = 59_999
        assertTrue(covers.isHeldBack("a"))
        now = 60_000
        assertFalse(covers.isHeldBack("a")) // the network may be back: ask again
        assertEquals(0, covers.size())
    }

    @Test fun anAddressThatNeverFailedIsNotHeldBack() {
        assertFalse(covers.isHeldBack("never"))
    }

    @Test fun atMostCapacityAddressesAreKeptOldestFirstOut() {
        covers.failed("a"); covers.failed("b"); covers.failed("c")
        covers.failed("a") // fails again: now the newest
        covers.failed("d")
        assertEquals(3, covers.size())
        assertFalse(covers.isHeldBack("b")) // the oldest went
        assertTrue(covers.isHeldBack("a"))
        assertTrue(covers.isHeldBack("c"))
        assertTrue(covers.isHeldBack("d"))
    }
}
