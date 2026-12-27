package shelftap.android.ui.staff

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.ui.AppTitleBar
import shelftap.android.ui.AppTopBar
import shelftap.android.ui.LocalContainer
import shelftap.android.ui.MenuItem
import shelftap.android.ui.MenuLayer
import shelftap.android.ui.NavLayout
import shelftap.android.ui.SideNav
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.rememberNavLayout
import shelftap.android.ui.theme.AdaptiveSize
import shelftap.android.ui.theme.LocalEffectTier

private const val SCAN = "staff/scan"
private const val RETURNS = "staff/returns"
private const val HOLDS = "staff/holds"
private const val ENROL = "staff/enrol"
private const val EXIT = "staff/exit"
private const val LOGOUT = "staff/logout" // a menu entry, not a screen

private val staffMenu = listOf(
    MenuItem(SCAN, R.string.staff_tab_scan, LucideIcons.ScanBarcode),
    MenuItem(RETURNS, R.string.staff_tab_returns, LucideIcons.Undo2),
    MenuItem(HOLDS, R.string.staff_tab_holds, LucideIcons.BookmarkCheck),
    MenuItem(ENROL, R.string.staff_tab_enrol, LucideIcons.Nfc),
    MenuItem(EXIT, R.string.staff_tab_exit, LucideIcons.ShieldAlert),
    MenuItem(LOGOUT, R.string.action_logout, LucideIcons.ArrowUpRight),
)

@StringRes
private fun titleOf(route: String): Int = staffMenu.first { it.route == route }.label

/** The librarian's app: five screens behind the same menu as the member's (a side menu on a wide window). */
@Composable
fun StaffShell() {
    val nav = rememberNavController()
    val session = LocalContainer.current.session
    val scope = rememberCoroutineScope()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route ?: SCAN
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var navFolded by rememberSaveable { mutableStateOf(false) }
    var toEnrol by rememberSaveable { mutableStateOf<String?>(null) } // the book the home screen sends to tagging
    val compact = rememberNavLayout() == NavLayout.COMPACT
    val tier = LocalEffectTier.current

    // Each screen keeps its state while another is shown (the tagging loop stays on its title), and back leads to the home screen.
    fun go(to: String) {
        if (to == LOGOUT) {
            scope.launch { session.logout() }
            return
        }
        nav.navigate(to) {
            popUpTo(SCAN) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Row(Modifier.fillMaxSize()) {
        if (!compact) {
            SideNav(
                staffMenu, current = route, width = if (navFolded) AdaptiveSize.railWidth else AdaptiveSize.sideWidth,
                centred = navFolded, showPill = false, onPill = {}, onSelect = ::go, onToggle = { navFolded = !navFolded },
            )
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val overlayOpen = menuOpen && compact
            Scaffold(
                topBar = {
                    if (compact) AppTopBar(titleOf(route), overlayOpen, onMenu = { menuOpen = !menuOpen }) else AppTitleBar(titleOf(route))
                },
            ) { padding ->
                Box(
                    Modifier.fillMaxSize().padding(padding).then(if (overlayOpen) Modifier.clearAndSetSemantics {} else Modifier),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(Modifier.fillMaxHeight().widthIn(max = AdaptiveSize.contentMax).fillMaxWidth()) {
                        NavHost(nav, startDestination = SCAN) {
                            composable(SCAN) { ScanScreen(onTag = { toEnrol = it; go(ENROL) }) }
                            composable(RETURNS) { ReturnScreen() }
                            composable(HOLDS) { HoldsScreen() }
                            composable(ENROL) { EnrolScreen(openCode = toEnrol, onOpened = { toEnrol = null }) }
                            composable(EXIT) { ExitScreen() }
                        }
                    }
                }
            }
            MenuLayer(
                visible = overlayOpen, tier = tier, items = staffMenu, current = route, backdrop = null,
                onSelect = { menuOpen = false; go(it) }, onDismiss = { menuOpen = false },
            )
        }
    }
}
