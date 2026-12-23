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
    fun theLoginClosesOnlyWhenADragPastTheThresholdIsLetGo() = runBlocking {
        var pulls = 0
        val pull = PullDownConnection(threshold = 100f) { pulls++ }
        fun drag(y: Float) {
            pull.onPreScroll(Offset(0f, y), NestedScrollSource.UserInput)
            pull.onPostScroll(Offset.Zero, Offset(0f, y), NestedScrollSource.UserInput)
        }
        drag(60f); pull.onPreFling(Velocity.Zero)
        drag(60f); pull.onPreFling(Velocity.Zero) // two short drags do not add up
        drag(120f); drag(-80f); pull.onPreFling(Velocity.Zero) // taken back in the same drag
        assertEquals(0, pulls)
        drag(60f); drag(60f); pull.onPreFling(Velocity.Zero)
        assertEquals(1, pulls)
    }
}
