package shelftap.android.ui

import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import shelftap.android.MainActivity
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.riseIn
import kotlin.test.assertTrue

/**
 * `riseIn` animates alpha and offset inside `graphicsLayer {}`, so the row that uses it should compose once and then only redraw while
 * it rises. The first version read the animation's value during composition (`progress.value == 1f && !active`), which made the row
 * recompose on every frame of the rise. This counts the compositions of a row while the main clock steps through the rise frame by frame.
 */
class RiseInRecompositionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun close() {
        scenario.close()
    }

    @Test fun aRisingRowComposesOnlyOnce() {
        compose.mainClock.autoAdvance = false
        var compositions = 0
        scenario.onActivity { activity ->
            val view = ComposeView(activity).apply {
                setContent {
                    CompositionLocalProvider(LocalEffectTier provides EffectTier.FULL) {
                        Row { compositions++ }
                    }
                }
            }
            (activity.window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        // 1 s in 16 ms frames: longer than the rise of the first row (Motion.RISE_MS)
        repeat(63) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        android.util.Log.i("RiseInRecomposition", "compositions=$compositions")
        assertTrue(compositions <= 2, "the row composed $compositions times while it rose")
    }

    @Composable
    private fun Row(onCompose: () -> Unit) {
        SideEffect { onCompose() }
        Box(Modifier.size(48.dp).riseIn(index = 0, enabled = true))
    }
}
