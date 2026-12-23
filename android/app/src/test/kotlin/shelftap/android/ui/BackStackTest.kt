package shelftap.android.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import shelftap.android.session.LogoutReason

class BackStackTest {
    private class Stack(start: List<String>) : ScreenStack {
        val screens = start.toMutableList()
        override val current get() = screens.lastOrNull()
        override fun popTo(route: String): Boolean {
            val at = screens.lastIndexOf(route)
            if (at < 0) return false
            while (screens.size > at + 1) screens.removeAt(screens.lastIndex)
            return true
        }

        override fun push(route: String) {
            screens += route
        }

        fun back() = screens.removeAt(screens.lastIndex)
    }

    private fun signedOut() = Stack(startStack(guest = true, reason = null))

    /** The screens back goes through, the current one first. */
    private fun Stack.backPath() = screens.asReversed().toList()

    @Test
    fun backWalksTheScreensInTheOrderTheyWereOpenedDownToScreenA() {
        val s = signedOut()
        listOf(LOGIN, REGISTER).forEach(s::show)
        assertEquals(listOf(REGISTER, LOGIN, WELCOME), s.backPath())
        val guest = signedOut()
        listOf(CATALOG, LOGIN, CARD_LOGIN).forEach(guest::show)
        assertEquals(listOf(CARD_LOGIN, LOGIN, CATALOG, WELCOME), guest.backPath())
    }

    @Test
    fun aScreenAlreadyUnderneathIsGoneBackToNotOpenedAgain() {
        val s = signedOut()
        listOf(LOGIN, REGISTER, LOGIN).forEach(s::show) // "log in instead" on the registration
        assertEquals(listOf(LOGIN, WELCOME), s.backPath())
        s.show(LOGIN) // the screen itself: nothing happens
        assertEquals(listOf(LOGIN, WELCOME), s.backPath())
    }

    @Test
    fun thePasswordButtonOfACardScreenReachedFromScreenAAddsTheLogin() {
        val s = signedOut()
        listOf(CARD_LOGIN, LOGIN).forEach(s::show)
        s.back()
        assertEquals(CARD_LOGIN, s.current)
    }

    @Test
    fun whereEachKindOfStartBegins() {
        assertEquals(listOf(WELCOME), startStack(guest = true, reason = null))
        assertEquals(listOf(WELCOME, LOGIN), startStack(guest = true, reason = LogoutReason.SESSION_EXPIRED)) // back still reaches screen A
        assertEquals(listOf(CATALOG), startStack(guest = false, reason = null))
        assertEquals(listOf(CATALOG), startStack(guest = true, reason = null, offline = true))
    }

    @Test
    fun aPullCountsWhenLongEnoughOrFlickedAndTheSecondOneCloses() {
        fun release(pulled: Float, velocity: Float, armed: Boolean = false) = releaseOf(pulled, velocity, threshold = 100f, fling = 1000f, armed)
        assertEquals(Release.SETTLE, release(60f, 0f, armed = true))
        assertEquals(Release.ARM, release(120f, 0f))
        assertEquals(Release.CLOSE, release(120f, 0f, armed = true))
        assertEquals(Release.CLOSE, release(20f, 1500f, armed = true)) // a flick
        assertEquals(Release.SETTLE, release(300f, -1500f, armed = true)) // flicked back up
        assertEquals(Release.SETTLE, release(0f, 1500f, armed = true)) // the content only flung, the panel never moved
    }

    @Test
    fun thePanelTakesWhatTheContentCannotScrollAndGivesItBackFirst() = runBlocking {
        var y = 0f
        val speeds = mutableListOf<Float>()
        val pull = PullDownConnection(offset = { y }, moveTo = { y = it }, release = { speeds += it })
        val user = NestedScrollSource.UserInput
        assertEquals(Offset.Zero, pull.onPreScroll(Offset(0f, -30f), user)) // panel at rest: the content scrolls
        assertEquals(Offset(0f, 50f), pull.onPostScroll(Offset.Zero, Offset(0f, 50f), user))
        assertEquals(Offset.Zero, pull.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.SideEffect)) // a fling moves nothing
        assertEquals(Offset(0f, -50f), pull.onPreScroll(Offset(0f, -80f), user)) // back up, the rest is the content's
        assertEquals(0f, y)
        assertEquals(Velocity.Zero, pull.onPreFling(Velocity(0f, 900f)))
        pull.onPostScroll(Offset.Zero, Offset(0f, 40f), user)
        assertEquals(Velocity(0f, 900f), pull.onPreFling(Velocity(0f, 900f)))
        assertEquals(listOf(900f), speeds)
    }
}
