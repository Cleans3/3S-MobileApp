package shelftap.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class AdaptiveLayoutTest {
    @Test
    fun phonesAreCompact() {
        assertEquals(NavLayout.COMPACT, navLayoutFor(360, 800))
        assertEquals(NavLayout.COMPACT, navLayoutFor(412, 960)) // 21:9
        assertEquals(NavLayout.COMPACT, navLayoutFor(599, 800))
    }

    @Test
    fun mediumWindowsKeepTheCompactMenu() {
        assertEquals(NavLayout.COMPACT, navLayoutFor(600, 800))
        assertEquals(NavLayout.COMPACT, navLayoutFor(686, 914)) // Z Fold8 open
        assertEquals(NavLayout.COMPACT, navLayoutFor(731, 411)) // a phone on its side
        assertEquals(NavLayout.COMPACT, navLayoutFor(839, 700))
    }

    @Test
    fun foldingOrUnfoldingAPhoneNeverChangesTheMenu() {
        val pairs = listOf(421 to 466 to (411 to 960), 416 to 657 to (686 to 914)) // Z Flip8 cover ↔ inner, Z Fold8 cover ↔ inner
        for ((folded, open) in pairs) assertEquals(navLayoutFor(folded.first, folded.second), navLayoutFor(open.first, open.second))
    }

    @Test
    fun wideWindowsGetTheSideMenu() {
        assertEquals(NavLayout.SIDE, navLayoutFor(900, 600))
        assertEquals(NavLayout.SIDE, navLayoutFor(960, 720))
        assertEquals(NavLayout.SIDE, navLayoutFor(1080, 792)) // Z TriFold fully open
    }

    @Test
    fun aPhoneOnItsSideKeepsTheCompactMenu() {
        assertEquals(NavLayout.COMPACT, navLayoutFor(844, 390)) // 840 to 900 wide
        assertEquals(NavLayout.COMPACT, navLayoutFor(960, 480)) // wide but 480 high or less
        assertEquals(NavLayout.SIDE, navLayoutFor(960, 481))
    }
}
