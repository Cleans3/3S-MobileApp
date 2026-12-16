package shelftap.android.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import shelftap.android.ui.theme.Spacing

/**
 * The page is drawn edge to edge, under the status bar, the top bar and the floating button, so it can scroll beneath them (the glass
 * and the fades of the mockup need something behind them). These are the heights of what covers the page's top and bottom: the first
 * item must start below [top] and the last one end above [bottom] at rest, and scroll past them.
 */
@Immutable
data class PageInsets(val top: Dp = Spacing.none, val bottom: Dp = Spacing.none)

val LocalPageInsets = compositionLocalOf { PageInsets() }

/**
 * The top bar's glass band reaches [Spacing.l] below the bar and fades out over that height ([GlassBand]): a page whose first line
 * is text starts this far below the bar, so the line is not drawn in the band's blur.
 */
val BelowBand = Spacing.xl

/**
 * Padding for the content of a scrolling page: its own [horizontal] and [vertical] margins plus the room the bars take. [top] is the
 * margin under the top bar when it differs from the one at the foot (a page whose first card or line would sit in the band: [BelowBand]).
 */
@Composable
fun pagePadding(horizontal: Dp = Spacing.none, vertical: Dp = Spacing.none, top: Dp = vertical): PaddingValues {
    val insets = LocalPageInsets.current
    return PaddingValues(start = horizontal, end = horizontal, top = insets.top + top, bottom = insets.bottom + vertical)
}
