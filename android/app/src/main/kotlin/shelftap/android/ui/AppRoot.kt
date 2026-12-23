package shelftap.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import shelftap.android.update.UpdateDialog
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import shelftap.android.R
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.GlassSize
import shelftap.android.session.LogoutReason
import shelftap.android.session.SessionState
import shelftap.android.ui.theme.AdaptiveSize
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.Motion
import shelftap.android.ui.theme.MenuSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.pressScale
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush

/**
 * The session state picks the screen: there is no back stack from a protected screen to the login. Logged out is not a
 * dead end: a guest can browse the catalog (plan §6.2); only borrowing and reserving ask for a login.
 */
@Composable
fun AppRoot() {
    val container = LocalContainer.current
    val session = container.session
    val state by session.state.collectAsStateWithLifecycle()
    val updateManager = container.updateManager
    val updateState by updateManager.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    LifecycleResumeEffect(updateManager) {
        updateManager.onAppResumed()
        onPauseOrDispose { }
    }
    LaunchedEffect(updateState.pendingConfirmIntent) {
        val confirm = updateState.pendingConfirmIntent ?: return@LaunchedEffect
        updateManager.consumeConfirmIntent()
        try {
            if (activity != null) activity.startActivity(confirm)
            else context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            updateManager.onInstallFailed()
        }
    }
    // The start screen shows while the stored session is checked and for at least SPLASH_MIN_MS, so its entrance is seen (a check that is
    // already done at start would otherwise replace it after a few frames). Kept across a rotation; the light tier (animations off) skips the wait.
    var startDone by rememberSaveable { mutableStateOf(false) }
    val tier = LocalEffectTier.current
    LaunchedEffect(tier) {
        if (!startDone) {
            if (tier != EffectTier.LIGHT) kotlinx.coroutines.delay(Motion.SPLASH_MIN_MS)
            startDone = true
        }
    }
    when (val s = if (!startDone && state !is SessionState.Loading) SessionState.Loading else state) {
        SessionState.Loading -> StartupScreen()
        is SessionState.LoggedOut -> {
            // Signed out with no reason (first start, or a logout by the member): the welcome screen first; its choice says where the app opens.
            // A forced logout (a reason) goes straight to the login with its notice. The choice is kept across a rotation, not across a new logout.
            var welcomed by rememberSaveable { mutableStateOf(false) }
            var entry by rememberSaveable { mutableStateOf(Entry.CATALOG) }
            if (s.reason == null && !welcomed) {
                WelcomeScreen(
                    onStart = { entry = Entry.LOGIN; welcomed = true },
                    onCard = { entry = Entry.CARD; welcomed = true },
                    onGuest = { entry = Entry.CATALOG; welcomed = true },
                    onRegister = { entry = Entry.REGISTER; welcomed = true },
                )
            } else {
                MainNav(guest = true, reason = s.reason, entry = entry)
            }
        }
        SessionState.Offline -> {
            // "Search books offline": the guest catalog, which falls back to the copy saved on the phone; back returns here.
            var browse by rememberSaveable { mutableStateOf(false) }
            BackHandler(enabled = browse) { browse = false }
            if (browse) MainNav(guest = true, reason = null) else OfflineScreen(onBrowse = { browse = true })
        }
        SessionState.Locked -> LockScreen()
        SessionState.PasswordChangeRequired -> ChangePasswordScreen(forced = true, onDone = {})
        SessionState.Active -> MainNav(guest = false, reason = null)
    }
    UpdateDialog(
        state = updateState,
        onUpdate = updateManager::startUpdate,
        onLater = updateManager::dismissPrompt,
        onOpenSettings = {
            val intent = updateManager.unknownSourcesIntent()
            if (activity != null) activity.startActivity(intent)
            else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
    )
}

@Composable
private fun LoggedOutHost(reason: LogoutReason?, startWithCard: Boolean = false, startWithRegister: Boolean = false, onGuest: (() -> Unit)? = null) {
    var forgot by rememberSaveable { mutableStateOf(false) }
    var forgotEmail by rememberSaveable { mutableStateOf("") } // an email is not a secret; it carries over so the login is prefilled after a reset
    var recovered by rememberSaveable { mutableStateOf(false) }
    var card by rememberSaveable { mutableStateOf(startWithCard) }
    var cccd by rememberSaveable { mutableStateOf(false) }
    var register by rememberSaveable { mutableStateOf(startWithRegister) } // the register screen takes the back button itself and discards what was typed
    BackHandler(enabled = card) { card = false } // back from the card login is the password login, not out of the app
    BackHandler(enabled = cccd) { cccd = false }
    // From 600 dp wide (a medium or wide window) the sign-in is two columns: shelves of books on the left, the screen on the right.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = maxWidth >= AdaptiveSize.signInSplitMin
        val screen: @Composable () -> Unit = {
            when {
                forgot -> ForgotPasswordScreen(
                    initialEmail = forgotEmail, onBack = { forgot = false },
                    onDone = { email -> forgotEmail = email; recovered = true; forgot = false },
                )
                register -> RegisterScreen(onBack = { register = false }, onLogin = { register = false; card = false })
                card -> CardLoginScreen(onBack = { card = false })
                cccd -> CccdLoginScreen(onBack = { cccd = false })
                else -> LoginScreen(reason, onCard = { card = true }, split = split, onGuest = onGuest, onRegister = { register = true }, onCccd = { cccd = true },
                    initialEmail = forgotEmail, notice = if (recovered) R.string.forgot_done else null,
                    onForgot = { typed -> if (typed.isNotBlank()) forgotEmail = typed.trim(); recovered = false; forgot = true },
                )
            }
        }
        if (split) SignInSplitFrame(screen) else screen()
    }
}

/** The glass circle behind the NFC glyph of the floating button. */

private const val CATALOG = "catalog"
private const val CHECKOUT = "checkout"
private const val LOGIN = "login"
private const val RECOMMEND = "recommend"

/** The screens that show a list and the detail of its chosen item side by side in a wide window (they take the whole page, not 720 dp of it). */
private val TWO_PANE_ROUTES = setOf("loans", "reservations", "account", RECOMMEND)

/** Where a signed-out member goes from the welcome screen. */
private enum class Entry { CATALOG, LOGIN, CARD, REGISTER }

private val memberMenu = listOf(
    MenuItem(CATALOG, R.string.tab_catalog, LucideIcons.MockupCatalog), MenuItem(RECOMMEND, R.string.tab_recommend_menu, LucideIcons.MockupRecommend),
    MenuItem("loans", R.string.tab_loans, LucideIcons.MockupLoans),
    MenuItem("reservations", R.string.tab_reservations, LucideIcons.MockupReservations),
    MenuItem("wallet", R.string.tab_wallet, LucideIcons.CreditCard),
    MenuItem("history", R.string.account_history, LucideIcons.MockupHistory), MenuItem("account", R.string.tab_account, LucideIcons.MockupAccount),
)
private val guestMenu = listOf(MenuItem(CATALOG, R.string.tab_catalog, LucideIcons.MockupCatalog), MenuItem(LOGIN, R.string.login_action, LucideIcons.LogIn))

/** What the top bar calls each screen that has one. Detail and password screens have no bar and use the system back. */
@StringRes
private fun titleOf(route: String?): Int? = when (route) {
    CATALOG -> R.string.tab_catalog
    "loans" -> R.string.tab_loans
    RECOMMEND -> R.string.tab_recommend
    CHECKOUT -> R.string.tab_checkout
    "reservations" -> R.string.tab_reservations
    "wallet" -> R.string.tab_wallet
    "history" -> R.string.account_history
    "account" -> R.string.tab_account
    LOGIN -> R.string.login_title // not "Đăng nhập": the button on this screen has that name, and two controls named alike confuse TalkBack
    else -> null
}

/**
 * The pages one level under the account (password, devices, my data): the bar shows ← and the page's name, like the catalog's list.
 * They have no title of their own in [titleOf], so no menu entry is selected and no self-checkout button is shown over them.
 */
private fun subTitleOf(route: String?): Int? = when (route) {
    "password" -> R.string.account_change_password
    "sessions" -> R.string.account_sessions
    "mydata" -> R.string.account_my_data
    else -> null
}

/** Screens one level down (list to detail, account to password) slide; screens at the same level fade through. */
private fun isDeep(route: String?) = route?.startsWith("title/") == true || route == "password" || route == "sessions" || route == "mydata"

/**
 * Going deeper, the new screen slides in over the old one from the right edge (the old one moves a third of the way to the left behind it);
 * going back, the same in reverse: the screen being left slides out to the right and the one under it returns from the left. Whole-screen
 * movement only, no fade and no scaling, so the page is on screen from the first frame of the move. Each screen paints its own
 * background (see [Screen]), so nothing shows through while two are on screen.
 */
private fun screenEnter(from: String?, to: String?, tier: EffectTier, back: Boolean, gesture: Int = NO_GESTURE): EnterTransition = when {
    tier == EffectTier.LIGHT -> if (isDeep(from) || isDeep(to)) fadeIn(tween(Motion.SHORT_FADE_MS)) else EnterTransition.None
    // A back gesture from the right edge moves the page left with the finger, so the screen under it comes in from the right.
    isDeep(from) || isDeep(to) -> slideInHorizontally(gestureSpec(tier, gesture)) { if (!back) it else if (gesture == EDGE_RIGHT) it / PARALLAX else -it / PARALLAX }
    else -> fadeIn(Motion.spec(tier, Motion.FADE_IN_MS, delayMs = Motion.FADE_OUT_MS)) // old screen out first, then the new one in
}

private fun screenExit(from: String?, to: String?, tier: EffectTier, back: Boolean, gesture: Int = NO_GESTURE): ExitTransition = when {
    tier == EffectTier.LIGHT -> if (isDeep(from) || isDeep(to)) fadeOut(tween(Motion.SHORT_FADE_MS)) else ExitTransition.None
    isDeep(from) || isDeep(to) -> slideOutHorizontally(gestureSpec(tier, gesture)) { if (!back) -it / PARALLAX else if (gesture == EDGE_RIGHT) -it else it }
    else -> fadeOut(Motion.spec(tier, Motion.FADE_OUT_MS))
}

/** The edge a back gesture starts from, as the platform numbers it (`BackEventCompat.EDGE_LEFT` = 0, `EDGE_RIGHT` = 1); [NO_GESTURE] for a button or a call. */
private const val EDGE_RIGHT = 1
private const val NO_GESTURE = -1

/** While the finger drags a back gesture the move follows it one to one (no easing); a button or a call uses the usual curve. */
private fun <T> gestureSpec(tier: EffectTier, gesture: Int): FiniteAnimationSpec<T> =
    if (gesture != NO_GESTURE && tier != EffectTier.LIGHT) tween(Motion.SCREEN_MS, easing = LinearEasing) else Motion.spec(tier, Motion.SCREEN_MS)

/** The screen underneath moves this fraction (1/3) of the width while the one above moves all of it. */
private const val PARALLAX = 3

/**
 * A screen of the navigation graph with its own page colour, so that two screens sliding past each other do not show through.
 * With [rounded] the screen's corners are rounded while it moves in or out (a back gesture drags it by them) and square at rest.
 */
@Composable
private fun AnimatedContentScope.Screen(rounded: Boolean = false, content: @Composable () -> Unit) {
    val tier = LocalEffectTier.current
    val corner by transition.animateDp(transitionSpec = { tween(Motion.SCREEN_MS, easing = LinearEasing) }, label = "screen corner") { state ->
        if (rounded && tier != EffectTier.LIGHT && state != EnterExitState.Visible) Radius.sheet else 0.dp
    }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val r = corner.toPx()
                shape = RoundedCornerShape(r)
                clip = r > 0f
            }
            .background(MaterialTheme.colorScheme.background),
    ) { content() }
}

private fun NavHostController.goTo(route: String) {
    if (currentDestination?.route == route) return
    val start = graph.findStartDestination()
    // When re-selecting an active non-start top-level tab that has child screens on top,
    // pop back to its root so the child screens are discarded instead of saved and restored.
    // Never popBackStack directly to the start destination, because it always stays at the
    // bottom of the back stack and popping to it would drop the current tab without saveState.
    if (route != start.route && popBackStack(route, inclusive = false)) return
    navigate(route) {
        popUpTo(start.id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun MainNav(guest: Boolean, reason: LogoutReason?, entry: Entry = Entry.CATALOG) {
    val nav = rememberNavController()
    var navFolded by rememberSaveable { mutableStateOf(false) } // the wide menu folded into the rail by the member
    val listPage = remember { mutableStateOf<ListPage?>(null) } // set by the catalog while its list is on screen: the bar then shows ← and its name
    val reserveBar = remember { mutableStateOf<ReserveAction?>(null) } // what the book page's reserve button says, drawn by the dock
    val subjectSearch = LocalContainer.current.subjectSearch
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val layout = rememberNavLayout()
    val compact = layout == NavLayout.COMPACT
    // The book open in the catalog's side pane of a wide window. Kept here, above the layouts, so a fold or an unfold keeps the book:
    // folding turns the pane into the book's page, unfolding turns a page opened from the catalog back into the pane.
    var sideBook by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(layout) {
        if (layout == NavLayout.SIDE) {
            menuOpen = false // the side menu replaces the ☰ menu; it must not be open again when the window folds back
            val entry = nav.currentBackStackEntry
            val id = entry?.arguments?.getString("id")
            if (entry?.destination?.route?.startsWith("title/") == true && id != null && nav.previousBackStackEntry?.destination?.route == CATALOG) {
                nav.popBackStack()
                sideBook = id
            }
        } else {
            sideBook?.let { id ->
                sideBook = null
                if (nav.currentBackStackEntry?.destination?.route == CATALOG) nav.navigate("title/$id")
            }
        }
    }
    val items = if (guest) guestMenu else memberMenu
    // The sign-in of a window that is not compact is a screen of its own: no menu beside it, no bar over it (the boards `Mid*` and `Wide*` sign-in).
    val signIn = route == LOGIN && layout != NavLayout.COMPACT
    val title = if (signIn) null else titleOf(route)
    val tier = LocalEffectTier.current
    val glass = tier != EffectTier.LIGHT
    val blurPx = with(LocalDensity.current) { MenuSize.pageBlur.toPx() }
    val backdrop = rememberBackdrop()
    // On the full tier the bands under the bars are glass (Haze): the page is their source while a screen with bands is shown (not on a book's page).
    val haze = rememberHazeState()
    val bands = glassBands() && !signIn && !(route?.startsWith("title/") == true)
    val overlayOpen = menuOpen && compact // a window that grew past the compact size has no ☰ menu to keep open
    // The whole page blurs and clears with the menu, all at once and by one value (the panel has no blur of its own).
    val pageBlur by animateFloatAsState(if (glass && overlayOpen) 1f else 0f, Motion.spec(tier, Motion.MENU_MS), label = "page blur")
    // Self-checkout is not in the menu: a button that is always in reach on the main screens (members only).
    val pillHere = !guest && title != null && route != CHECKOUT
    // A guest has the pill that asks for a login, on the catalog of a compact window.
    val guestPill = guest && compact && route == CATALOG && listPage.value == null
    // A book is open: its page (a route), or on a wide window its pane (the page has published its reserve button).
    val bookOpen = route?.startsWith("title/") == true || (layout == NavLayout.SIDE && reserveBar.value != null)
    val dockOnBar = !guest && bookOpen
    val showDock = !guest && (pillHere || dockOnBar) && !overlayOpen
    // A compact window wider than a phone (a Fold8 open, a phone on its side) keeps the phone's page, held to a readable width in the
    // middle: same cards, same type, the catalog's list simply gets its second column. Under 528 dp wide (every phone) nothing changes.
    val contentMax = if (signIn) Dp.Unspecified else when (layout) {
        NavLayout.COMPACT -> if (route == CATALOG) AdaptiveSize.contentMaxCatalog else AdaptiveSize.contentMax
        NavLayout.SIDE -> if (route == CATALOG || route in TWO_PANE_ROUTES) Dp.Unspecified else AdaptiveSize.contentMaxWide
    }

    Row(Modifier.fillMaxSize()) {
        // The side menu slides in from the left edge when the window opens wide, and out when it folds (none on the light tier).
        AnimatedVisibility(
            visible = !compact && !signIn,
            enter = if (tier == EffectTier.LIGHT) EnterTransition.None else expandHorizontally(Motion.spec(tier, Motion.SCREEN_MS)) + fadeIn(Motion.spec(tier, Motion.SCREEN_MS)),
            exit = if (tier == EffectTier.LIGHT) ExitTransition.None else shrinkHorizontally(Motion.spec(tier, Motion.SCREEN_MS)) + fadeOut(Motion.spec(tier, Motion.FADE_OUT_MS)),
        ) {
            SideNav(
                items, current = route, width = if (navFolded) AdaptiveSize.railWidth else AdaptiveSize.sideWidth,
                centred = navFolded, showPill = false, onPill = { nav.goTo(CHECKOUT) }, onSelect = { nav.goTo(it) },
                onToggle = { navFolded = !navFolded },
            )
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Scaffold(
                topBar = {
                    val onBookPage = route?.startsWith("title/") == true
                    val subTitle = subTitleOf(route)
                    if (subTitle != null) {
                        // A page under the account: the bar is there like on every page, so the page starts below it, and its ← goes back.
                        if (compact) {
                            AppTopBar(
                                R.string.tab_account, overlayOpen, onMenu = { menuOpen = !menuOpen }, centred = true,
                                back = true, onBack = { nav.popBackStack() }, backTitle = subTitle, backDescription = R.string.back_to_account,
                            )
                        } else {
                            AppTitleBar(subTitle)
                        }
                    } else if (title != null || (compact && onBookPage)) {
                        if (compact && (route == CATALOG || onBookPage)) {
                            // The mockup's catalog bar: the library's name in the middle, a round account button (the login for a guest).
                            // On a book's page the one bar stays and its menu button turns into the back button (same place, same button).
                            AppTopBar(
                                R.string.catalog_bar_title, overlayOpen, onMenu = { menuOpen = !menuOpen }, centred = true,
                                accountDescription = stringResource(if (guest) R.string.login_title else R.string.open_account),
                                loginLabel = if (guest) stringResource(R.string.login_action) else null, onLogin = if (guest) ({ nav.goTo(LOGIN) }) else null,
                                onAccount = { nav.goTo(if (guest) LOGIN else "account") },
                                back = onBookPage || listPage.value != null,
                                onBack = { listPage.value?.onBack?.invoke() ?: nav.popBackStack() },
                                backTitle = if (onBookPage) null else listPage.value?.title,
                            )
                        } else if (title != null) {
                            if (compact) AppTopBar(title, overlayOpen, onMenu = { menuOpen = !menuOpen }) else AppTitleBar(title)
                        }
                    }
                },
                floatingActionButton = {
                    // On a book's page the same button stays, folded to its icon, in the place of the reserve bar's round "borrow" button.
                    if (compact && showDock) ActionDock(onBar = dockOnBar, reserve = reserveBar.value, onCheckout = { nav.goTo(CHECKOUT) }, maxBarWidth = AdaptiveSize.contentMax)
                    else if (guestPill && !overlayOpen) GuestLoginPill(onClick = { nav.navigate(LOGIN) })
                },
                floatingActionButtonPosition = FabPosition.Center,
            ) { padding ->
                // With the menu open the page behind it is out of reach: TalkBack reads the menu, not the screen under it.
                // The page is drawn edge to edge: it scrolls under the status bar, the top bar and the floating button, and each screen
                // keeps its first and last item clear of them with [pagePadding]. A book's page paints its colour field up to the top edge itself.
                val titleRoute = route?.startsWith("title/") == true
                val insets = if (titleRoute) PageInsets() else PageInsets(
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + (if (pillHere || guestPill) Spacing.pillClearance else Spacing.none),
                )
                Box(
                    Modifier.fillMaxSize()
                        .padding(
                            start = padding.calculateStartPadding(LayoutDirection.Ltr), end = padding.calculateEndPadding(LayoutDirection.Ltr),
                            bottom = if (titleRoute) padding.calculateBottomPadding() else Spacing.none,
                        )
                        // The page is blurred lightly (the mockup's 3 px) and records itself for the strong blur right behind the panel.
                        // Both read their flag in the draw phase and cost nothing while the menu is shut.
                        .graphicsLayer { if (pageBlur > 0.01f) renderEffect = BlurEffect(blurPx * pageBlur, blurPx * pageBlur, TileMode.Clamp) }
                        .then(if (glass) Modifier.recordBackdrop(backdrop) else Modifier)
                        .then(if (overlayOpen) Modifier.clearAndSetSemantics {} else Modifier),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    CompositionLocalProvider(LocalPageInsets provides insets, LocalReserveBar provides reserveBar, LocalListPage provides listPage) {
                    // The page content is the source of the glass bands. The bands themselves are drawn beside it (further down), not inside it:
                    // a band inside its own source blurs nothing.
                    Box(Modifier.fillMaxHeight().widthIn(max = contentMax).fillMaxWidth().then(if (bands) Modifier.hazeSource(haze) else Modifier)) {
                        NavHost(
                            nav, startDestination = if (guest && (reason != null || entry != Entry.CATALOG)) LOGIN else CATALOG,
                            enterTransition = { screenEnter(initialState.destination.route, targetState.destination.route, tier, back = false) },
                            exitTransition = { screenExit(initialState.destination.route, targetState.destination.route, tier, back = false) },
                            popEnterTransition = { screenEnter(initialState.destination.route, targetState.destination.route, tier, back = true) },
                            popExitTransition = { screenExit(initialState.destination.route, targetState.destination.route, tier, back = true) },
                            // The back gesture: the platform default shrinks the page to 70% and fades it; here it slides like the button's back does.
                            predictivePopEnterTransition = { edge -> screenEnter(initialState.destination.route, targetState.destination.route, tier, back = true, gesture = edge) },
                            predictivePopExitTransition = { edge -> screenExit(initialState.destination.route, targetState.destination.route, tier, back = true, gesture = edge) },
                        ) {
                            composable(CATALOG) {
                                Screen {
                                    val onLogin = if (guest) ({ nav.navigate(LOGIN) }) else null
                                    // One catalog for every width, so its scroll and the words being typed survive a fold: a wide window only adds
                                    // the book's pane beside it.
                                    CatalogTwoPane(
                                        side = layout == NavLayout.SIDE, selected = sideBook, onSelect = { sideBook = it },
                                        onOpenPage = { nav.navigate("title/$it") }, onLogin = onLogin,
                                        onCheckout = if (guest) null else ({ nav.goTo(CHECKOUT) }), onRecommend = if (guest) null else ({ nav.goTo(RECOMMEND) }),
                                    )
                                }
                            }
                            composable("title/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                                Screen(rounded = true) {
                                    TitleDetailScreen(
                                        it.arguments?.getString("id").orEmpty(), onLogin = if (guest) ({ nav.navigate(LOGIN) }) else null,
                                        onCheckout = if (guest) null else ({ nav.goTo(CHECKOUT) }),
                                        // On a compact window the top bar's own button is the back button; the page draws one only without that bar.
                                        onBack = if (compact) null else ({ nav.popBackStack() }), barInDock = !guest,
                                        // A subject on the page becomes the catalog's search: back to the catalog, which takes it.
                                        onSubject = { subject ->
                                            subjectSearch.value = subject
                                            if (!nav.popBackStack(CATALOG, false)) nav.goTo(CATALOG)
                                        },
                                    )
                                }
                            }
                            composable(LOGIN) { Screen { LoggedOutHost(reason, startWithCard = entry == Entry.CARD, startWithRegister = entry == Entry.REGISTER, onGuest = { nav.goTo(CATALOG) }) } }
                            composable(RECOMMEND) { Screen { RecommendScreen(onOpen = { nav.navigate("title/$it") }, onCatalog = { nav.goTo(CATALOG) }, onAccount = { nav.goTo("account") }) } }
            composable("loans") { Screen { LoansScreen() } }
                            composable(CHECKOUT) { Screen { CheckoutScreen(onLoans = { nav.goTo("loans") }) } }
                            composable("reservations") { Screen { ReservationsScreen() } }
                            composable("wallet") { Screen { WalletScreen() } }
                            composable("account") { Screen { AccountScreen(onHistory = { nav.goTo("history") }, onChangePassword = { nav.navigate("password") }, onSessions = { nav.navigate("sessions") }, onMyData = { nav.navigate("mydata") }) } }
                            composable("history") { Screen { HistoryScreen(onAccount = { nav.goTo("account") }) } }
                            composable("mydata") { Screen(rounded = true) { MyDataScreen() } }
                            composable("sessions") { Screen(rounded = true) { SessionsScreen() } }
                            composable("password") { Screen(rounded = true) { ChangePasswordScreen(forced = false, onDone = { nav.popBackStack() }) } }
                        }
                        // On a wide window the dock is a round icon in the page's lower right corner and grows into the reserve bar when a book
                        // is open. It lives in this box, which is as wide as the page, so the bar never runs past the page's edge.
                        if (!compact && showDock) {
                            ActionDock(
                                onBar = dockOnBar, reserve = reserveBar.value, onCheckout = { nav.goTo(CHECKOUT) },
                                modifier = Modifier.align(Alignment.BottomEnd)
                                    .padding(end = Spacing.xl, bottom = Spacing.xl + (if (titleRoute) Spacing.none else padding.calculateBottomPadding())),
                                restIcon = true, lift = false, sideMargin = Spacing.none, maxBarWidth = AdaptiveSize.dockBarMax,
                                maxBarFraction = if (layout == NavLayout.SIDE) SIDE_PANE_SHARE else 1f, // two panes: the bar stays in the book's pane
                            )
                        }
                    }
                    }
                    // Soft fades of the page colour where the page runs under the bars, so a title or the floating button always sits on
                    // something calm. (Where the tier allows, the blur of the mockup goes here too.)
                    if (!titleRoute && !signIn) {
                        if (bands) {
                            GlassBand(haze, insets.top + Spacing.l, fromTop = true, modifier = Modifier.align(Alignment.TopCenter))
                            // The foot: glass behind the floating button too (a member's pill, or the guest's login pill).
                            if ((pillHere || guestPill) && compact) GlassBand(haze, insets.bottom, fromTop = false, modifier = Modifier.align(Alignment.BottomCenter))
                        } else {
                            FadeBand(insets.top - Spacing.touch / 2, fromTop = true, modifier = Modifier.align(Alignment.TopCenter)) // status bar and half the top bar
                            // the system inset and the lower half of the floating button and its margin
                            if (pillHere && compact) FadeBand(insets.bottom - Spacing.pillClearance / 2, fromTop = false, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            MenuLayer(
                visible = overlayOpen, tier = tier, items = items, current = route, backdrop = if (glass) backdrop else null,
                onSelect = { menuOpen = false; nav.goTo(it) }, onDismiss = { menuOpen = false },
            )
        }
    }
}

/**
 * The menu panel with its exit: it leaves the way it came, shrinking toward the button's corner and fading (200 ms); at once on
 * the light tier. A separate function, because inside the navigation [Row] a bare AnimatedVisibility would take the row as its receiver.
 */
@Composable
private fun MenuLayer(
    visible: Boolean, tier: EffectTier, items: List<MenuItem>, current: String?, backdrop: BackdropState?, onSelect: (String) -> Unit, onDismiss: () -> Unit,
) {
    // One value runs the panel and the dimming: up to 1 when the menu opens, back to 0 when it closes (at once on the
    // light tier). The overlay stays composed while it runs down, so the exit is the opening played backwards, with nothing scaled.
    val open = remember { Animatable(0f) }
    val panel = remember { Animatable(0f) }
    LaunchedEffect(visible, tier) { open.animateTo(if (visible) 1f else 0f, if (visible) Motion.spec(tier, Motion.MENU_MS) else Motion.exitSpec(tier, Motion.MENU_EXIT_MS)) }
    LaunchedEffect(visible, tier) { panel.animateTo(if (visible) 1f else 0f, if (visible) Motion.spec(tier, Motion.PANEL_IN_MS) else Motion.exitSpec(tier, Motion.PANEL_OUT_MS)) }
    // The page is recorded for the panel's own blur from the moment the menu opens until the panel is gone, not until it starts to close:
    // when the recording stopped at once, the panel went on drawing the page as it was when it opened, a frozen blurred rectangle over a page
    // that was already coming back into focus.
    if (backdrop != null) {
        LaunchedEffect(visible, backdrop) {
            if (visible) {
                backdrop.enabled = true
            } else {
                snapshotFlow { open.value <= 0f && panel.value <= 0f }.first { it }
                backdrop.enabled = false
            }
        }
    }
    if (visible || open.value > 0f || panel.value > 0f) {
        MenuOverlay(items, current = current, backdrop = backdrop, open = { open.value }, panel = { panel.value }, interactive = visible, onSelect = onSelect, onDismiss = onDismiss)
    }
}

/** A band that fades the page colour out over [height]: solid at the screen's edge, clear at the other end. Draws only, never takes a touch. */
@Composable
internal fun FadeBand(height: Dp, fromTop: Boolean, modifier: Modifier = Modifier) {
    val bg = MaterialTheme.shelfTap.bg
    val solid = bg.copy(alpha = FADE_SOLID)
    val stops = if (fromTop) arrayOf(0f to solid, FADE_HOLD to solid, 1f to bg.copy(alpha = 0f)) else arrayOf(0f to bg.copy(alpha = 0f), 1f - FADE_HOLD to solid, 1f to solid)
    Box(modifier.fillMaxWidth().height(height).background(Brush.verticalGradient(colorStops = stops)))
}

/** How opaque the fade is where it meets the edge, and how much of its height stays that way before it fades. */
private const val FADE_SOLID = 0.6f
private const val FADE_HOLD = 0.25f

/** The share of the two-pane window that the book's pane takes (the weights 1 and 1.3 of [CatalogTwoPane]). */
private const val SIDE_PANE_SHARE = 1.3f / 2.3f // the weights 1 and 1.3 (PANE_WEIGHT) of the two panes

/**
 * The catalog at every width. On a wide window ([side]) it shows the chosen book beside the list, so picking a book does not leave the list;
 * elsewhere a book opens as its own page ([onOpenPage]). The catalog is the same composable in both, so its state is kept across a fold.
 */
@Composable
private fun CatalogTwoPane(
    side: Boolean, selected: String?, onSelect: (String?) -> Unit, onOpenPage: (String) -> Unit,
    onLogin: (() -> Unit)?, onCheckout: (() -> Unit)?, onRecommend: (() -> Unit)? = null,
) {
    val subjectSearch = LocalContainer.current.subjectSearch
    val tier = LocalEffectTier.current
    val open = side && selected != null
    // The back gesture closes the pane first. The book's pane takes its room only while a book is open and gives it back to the list
    // when it is closed (the cross on the page): its share of the width eases between 0 and 1.3.
    BackHandler(enabled = open) { onSelect(null) }
    val share by animateFloatAsState(if (open) PANE_WEIGHT else 0f, Motion.spec(tier, Motion.SCREEN_MS), label = "pane")
    var shown by remember { mutableStateOf(selected) } // the last book, kept on screen while the pane closes
    if (selected != null) shown = selected
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            CatalogScreen(onOpen = { if (side) onSelect(it) else onOpenPage(it) }, guest = onLogin != null, onRecommend = onRecommend)
        }
        val id = shown
        if (side && id != null && share > 0.01f) {
            VerticalDivider()
            Box(Modifier.weight(share).fillMaxHeight().clipToBounds()) {
                // The book's colour field runs to the top edge of the pane, as on a phone: no strip is kept free for a bar (the window's title is
                // over the list, not over this pane).
                TitleDetailScreen(
                    id, onLogin = onLogin, onCheckout = onCheckout, onSubject = { subjectSearch.value = it }, barInDock = onLogin == null,
                    onClose = { onSelect(null) },
                )
            }
        }
    }
}

private const val PANE_WEIGHT = 1.3f
