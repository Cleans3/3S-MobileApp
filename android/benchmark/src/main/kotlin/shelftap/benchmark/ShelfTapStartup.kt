package shelftap.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * C1 on the product app, not the lab app: cold start of `shelftap.android` (the `measure` build: R8, non-debuggable, profileable)
 * with no ahead-of-time code (`st.compilation none`, as right after an install that skips the profile) and with its Baseline Profile
 * installed (`profile`). Run with `-e class shelftap.benchmark.ShelfTapStartup -e st.target shelftap.android -e st.compilation none|profile -e st.iters N`.
 */
@RunWith(AndroidJUnit4::class)
class ShelfTapStartup {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStart() = rule.measureRepeated(
        packageName = Args.str("st.target", "shelftap.android"),
        metrics = listOf(StartupTimingMetric()),
        compilationMode = when (Args.compilation) {
            "none" -> CompilationMode.None()
            "profile" -> CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require)
            "full" -> CompilationMode.Full()
            else -> error("st.compilation must be none|profile|full")
        },
        startupMode = StartupMode.COLD,
        iterations = Args.iterations,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
    }
}
