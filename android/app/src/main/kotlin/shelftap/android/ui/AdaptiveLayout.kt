package shelftap.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * How the app navigates at the current window size (plan §6.4). The window, not the device: a phone in landscape, a split screen and a
 * folded-open phone all land here by their size.
 * - [COMPACT] (under 900 dp wide, or 480 dp high or less): the ☰ menu and the floating checkout button. A window wider than a phone keeps
 *   this menu too, with its content held to a readable width, so folding or unfolding a phone (Z Flip8 cover 421 dp ↔ inner 411 dp,
 *   Z Fold8 cover 416 dp ↔ inner 686 dp, Z TriFold folded 411 dp) never changes how the app is navigated.
 * - [SIDE] (900 dp and up, and more than 480 dp high): a fixed side menu on the left, and the catalog as list and detail side by side. Only a
 *   window this wide (a Z TriFold fully open, 1080 dp) has room to add a pane without taking it from the page.
 * There is no rail any more (2026-12-01): a rail at 600 to 840 dp made the Fold8 switch menus on every fold.
 */
enum class NavLayout { COMPACT, SIDE }

fun navLayoutFor(widthDp: Int, heightDp: Int): NavLayout = when {
    widthDp < 900 || heightDp <= 480 -> NavLayout.COMPACT
    else -> NavLayout.SIDE
}

@Composable
fun rememberNavLayout(): NavLayout {
    val config = LocalConfiguration.current
    return navLayoutFor(config.screenWidthDp, config.screenHeightDp)
}
