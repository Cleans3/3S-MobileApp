package shelftap.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import shelftap.android.R
import shelftap.android.api.TitleDetail
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.icons.LucideMorphs
import shelftap.android.ui.icons.MorphIcon
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.HeroSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.busyFill
import shelftap.android.ui.theme.coverColors
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.pressScale
import shelftap.android.ui.theme.shelfTap

/** How far the cover's colour is lightened to make the field behind the jacket. */
private const val HERO_FIELD_TINT = 0.35f
private const val BOOK_TILT = -3f
/** The board uses 0.62 over a blur; with no blur the page text would show through the bar, so it is denser. */
private const val BAR_FILL = 0.92f
private const val CHIP_FILL = 0.8f

/**
 * A book's page, built to the board `Detail`: a colour field with the jacket tilted on it that fades into the page, glass back
 * button, subject chips, title, author, two tiles, and a glass bar at the foot with the reserve button (and, for a member,
 * a round button to borrow by tapping the book). [onLogin] is set for a guest: reserving then asks for a login.
 * [onBack] is null when the page sits in a pane beside the list. [onCheckout] opens the self-checkout (members).
 * Not shown, because the API has no such data: the shelf and the loan period, the description.
 */
@Composable
fun TitleDetailScreen(
    titleId: String, onLogin: (() -> Unit)? = null, onCheckout: (() -> Unit)? = null, onBack: (() -> Unit)? = null, barInDock: Boolean = false,
    onSubject: ((String) -> Unit)? = null, onClose: (() -> Unit)? = null,
) {
    val vm = appViewModel(key = "title-$titleId") { TitleViewModel(it.repository, titleId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    // Each time the page opens or comes back, or another book is picked in the pane beside the list: the copies on the shelf may have
    // changed (the view model is kept for the session).
    LifecycleResumeEffect(titleId) {
        vm.refresh()
        onPauseOrDispose { }
    }
    RefreshBox(refreshing, onRefresh = { vm.refresh(pulled = true) }) {
        LoadView(state.title, onRetry = vm::load, loading = { SkeletonList(rows = 1, modifier = Modifier.fillMaxSize()) }) { t ->
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Hero(t)
                    Info(
                        t,
                        message = state.message?.asString(),
                        error = state.error,
                        errorOffline = state.errorOffline,
                        retryableError = state.errorIsRetryableRefresh,
                        offerQueue = state.offerQueue,
                        partial = state.partial,
                        onSubject = onSubject,
                        onRetry = { vm.refresh(pulled = true) },
                        onJoinQueue = vm::joinQueue,
                    )
                    Spacer(Modifier.height(HeroSize.barClearance))
                }
                if (onClose != null) {
                    // In a pane beside the list: a cross that closes the pane, so the list gets its room back.
                    GlassCircleButton(onClick = onClose, description = stringResource(R.string.title_close_pane), modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = GlassSize.page, top = Spacing.s)) {
                        LucideIcon(LucideIcons.X, tint = MaterialTheme.shelfTap.ink, size = GlassSize.menuIcon)
                    }
                } else if (onBack != null) {
                    GlassCircleButton(onClick = onBack, description = stringResource(R.string.back_to_catalog), modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = GlassSize.page, top = Spacing.s)) {
                        LucideIcon(LucideIcons.ArrowLeft, tint = MaterialTheme.shelfTap.ink, size = GlassSize.menuIcon)
                    }
                }
                val owner = remember { Any() }
                val reserve = reserveActionOf(
                    owner, state.busy, state.reserved, state.message != null, guest = onLogin != null, shelfCopies = t.copiesAvailable,
                    heldHere = state.heldHere, holdUntil = state.holdUntil, onReserve = onLogin ?: vm::requestReserve,
                )
                val dock = LocalReserveBar.current.takeIf { barInDock }
                if (dock != null) {
                    // The button is drawn by the dock at the foot of the screen (it does not slide with this page): hand it what to say and do.
                    SideEffect { dock.value = reserve }
                    DisposableEffect(owner) { onDispose { if (dock.value?.owner === owner) dock.value = null } }
                } else {
                    ActionBar(reserve, guest = onLogin != null, onCheckout = onCheckout, modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
            state.pendingReserve?.let { pending ->
                ReserveConfirmDialog(
                    title = t.title,
                    shelfCopies = pending.shelfCopies,
                    onConfirm = vm::confirmReserve,
                    onDismiss = vm::dismissReserve,
                )
            }
        }
    }
}

/** The colour field of the cover's colour, the tilted jacket on it, and a fade into the page at the foot. (The board's two soft circles are left out: only the book and its field.) */
@Composable
private fun Hero(t: TitleDetail) {
    val (cover, ink) = coverColors(t.title)
    val field = lerp(cover, Color.White, HERO_FIELD_TINT)
    val page = MaterialTheme.colorScheme.background
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // The field and the jacket shrink together on a narrow or a short window, so the page's text is not pushed off the screen.
        val s = heroScale(maxWidth.value, LocalConfiguration.current.screenHeightDp.toFloat())
        Box(Modifier.fillMaxWidth().height(HeroSize.height * s).clearAndDecorative().background(field)) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = HeroSize.jacketTop * s).size(HeroSize.jacketWidth * s, HeroSize.jacketHeight * s)) {
                // Laid out at its full size and scaled, so its lettering shrinks with it.
                Jacket(t, cover, ink, Modifier.wrapContentSize(unbounded = true).graphicsLayer { scaleX = s; scaleY = s })
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(HeroSize.fade * s).background(Brush.verticalGradient(listOf(Color.Transparent, page))))
        }
    }
}

/** How much of its full size (448 dp tall, made for a 390 dp wide phone) the colour field takes: less on a narrower window and on a short one, never under 60%. */
internal fun heroScale(widthDp: Float, screenHeightDp: Float): Float =
    minOf(widthDp / HERO_DESIGN_WIDTH, HERO_SHARE_OF_SCREEN * screenHeightDp / HERO_DESIGN_HEIGHT).coerceIn(HERO_MIN_SCALE, 1f)

private const val HERO_DESIGN_WIDTH = 390f
private const val HERO_DESIGN_HEIGHT = 448f
private const val HERO_SHARE_OF_SCREEN = 0.62f
private const val HERO_MIN_SCALE = 0.6f

/** The tilted jacket: the image when the book has one, else its colour with the title and author in large letters. Fixed-size lettering, as on a real jacket. */
@Composable
private fun Jacket(t: TitleDetail, cover: Color, ink: Color, modifier: Modifier) {
    val shape = RoundedCornerShape(topStart = Radius.spine, topEnd = Radius.cover, bottomEnd = Radius.cover, bottomStart = Radius.spine)
    val url = LocalContainer.current.baseUrl.let { base -> t.coverUrl?.let { base.resolve(it)?.toString() } }
    Box(
        modifier.size(HeroSize.jacketWidth, HeroSize.jacketHeight).graphicsLayer { rotationZ = BOOK_TILT }
            .shadow(HeroSize.jacketShadow, shape).clip(shape).background(cover),
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            FixedScale {
                Column(Modifier.fillMaxSize().padding(start = Spacing.xl + Spacing.xs, top = Spacing.xl, end = Spacing.l + Spacing.xs, bottom = Spacing.l + Spacing.xs), verticalArrangement = Arrangement.SpaceBetween) {
                    Text(t.title, style = ShelfTapText.jacketTitle, color = ink, maxLines = 5)
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
                        Box(Modifier.width(HeroSize.rule).height(HeroSize.ruleThickness).background(ink))
                        Text(t.authors.joinToString(", "), style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 2)
                    }
                }
            }
        }
    }
}

/** Subjects, title, author, availability and ISBN. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Info(
    t: TitleDetail,
    message: String?,
    error: UiText?,
    errorOffline: Boolean,
    retryableError: Boolean,
    offerQueue: Boolean,
    partial: Boolean,
    onSubject: ((String) -> Unit)?,
    onRetry: () -> Unit,
    onJoinQueue: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxWidth().padding(horizontal = HeroSize.contentInset).offset(y = -HeroSize.overlap),
        verticalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2),
    ) {
        if (t.subjects.isNotEmpty()) {
            // A subject opens the search for it. Its touch area is 48 dp tall; the pill itself keeps its size.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                t.subjects.forEach { subject ->
                    val description = stringResource(R.string.title_subject_search, subject)
                    val tap = if (onSubject != null) {
                        Modifier.minimumInteractiveComponentSize().pressable(CircleShape, onClick = { onSubject(subject) }).semantics { contentDescription = description }
                    } else {
                        Modifier.padding(vertical = Spacing.xs).clip(CircleShape)
                    }
                    Text(
                        subject, style = MaterialTheme.typography.labelMedium, color = c.ink2,
                        modifier = tap.background(c.glass.copy(alpha = CHIP_FILL)).padding(horizontal = Spacing.m, vertical = Spacing.xs + Spacing.xs / 2),
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(t.title, style = ShelfTapText.detailTitle)
            if (t.authors.isNotEmpty()) Text(t.authors.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = c.ink2)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            InfoTile(
                stringResource(R.string.title_status), if (partial) stringResource(R.string.catalog_available, t.copiesAvailable) else stringResource(R.string.title_copies, t.copiesAvailable, t.copiesTotal),
                valueColor = if (t.copiesAvailable > 0) c.ok else c.ink, modifier = Modifier.weight(1f),
            )
            InfoTile("ISBN", t.isbn, valueColor = c.ink, modifier = Modifier.weight(1f))
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.ok) }
        if (error != null) {
            if (retryableError) ErrorBanner(error, offline = errorOffline, onRetry = onRetry)
            else ErrorText(error)
        }
        if (offerQueue) {
            SecondaryButton(onClick = onJoinQueue, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.title_join_queue))
            }
        }
    }
}

@Composable
private fun InfoTile(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    Column(modifier.clip(RoundedCornerShape(Radius.tile + Spacing.xs)).background(c.surface).padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.ink3)
        Text(value, style = MaterialTheme.typography.titleSmall, color = valueColor)
    }
}

@Composable
private fun ReserveConfirmDialog(title: String, shelfCopies: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val fromShelf = shelfCopies >= 1
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = {
            Text(stringResource(if (fromShelf) R.string.reserve_confirm_title else R.string.reserve_confirm_queue_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                when {
                    shelfCopies >= 1 -> {
                        Text(stringResource(R.string.reserve_confirm_available, shelfCopies), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.reserve_confirm_pickup), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.shelfTap.ink2)
                    }
                    shelfCopies == 0 -> {
                        Text(stringResource(R.string.reserve_confirm_queue), style = MaterialTheme.typography.bodyMedium)
                    }
                    else -> {
                        Text(stringResource(R.string.reserve_confirm_unknown), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(if (fromShelf) R.string.reserve_confirm_action else R.string.reserve_confirm_queue_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * What the reserve button says and does for the page's current state (Contract C2), by the copies on the shelf ([shelfCopies]):
 * with 1 or more copies free it holds one to collect at the desk; with 0 (or unknown offline) it queues. One reservation per
 * member per title; the confirmation dialog shows the free count and pickup window before sending.
 */
@Composable
internal fun reserveActionOf(
    owner: Any, busy: Boolean, reserved: Boolean, confirmed: Boolean, guest: Boolean, shelfCopies: Int, heldHere: Int, holdUntil: String?,
    onReserve: () -> Unit,
): ReserveAction {
    val c = MaterialTheme.shelfTap
    val mode = reserveModeOf(busy, reserved, guest, shelfCopies, heldHere)
    val (fill, ink) = when (mode) {
        ReserveMode.LOGIN, ReserveMode.RESERVE, ReserveMode.HOLD -> c.primary to c.onPrimary
        ReserveMode.SENDING -> busyFill to Color.White
        ReserveMode.RESERVED, ReserveMode.HELD -> okFill to Color.White
    }
    val label = when (mode) {
        ReserveMode.LOGIN -> stringResource(R.string.title_reserve_login)
        ReserveMode.SENDING -> stringResource(R.string.title_reserving)
        ReserveMode.RESERVED -> stringResource(if (confirmed) R.string.title_reserve_confirmed else R.string.title_reserve_done)
        ReserveMode.HELD -> stringResource(R.string.title_held, holdUntil.orEmpty())
        ReserveMode.HOLD -> stringResource(R.string.title_hold)
        ReserveMode.RESERVE -> stringResource(R.string.title_reserve)
    }
    return ReserveAction(owner, label, fill, ink, enabled = mode.enabled, reserved = !guest && (reserved || heldHere > 0), onClick = onReserve)
}

/** The reserve button's states; [enabled] says whether a tap opens the confirmation dialog (or login for guests). */
internal enum class ReserveMode(val enabled: Boolean) {
    LOGIN(true), SENDING(false), RESERVED(false), HELD(false), HOLD(true), RESERVE(true),
}

/** The rule behind [reserveActionOf], kept apart so a unit test can check it. An unknown count (offline) leaves it to the server. */
internal fun reserveModeOf(busy: Boolean, reserved: Boolean, guest: Boolean, shelfCopies: Int, heldHere: Int): ReserveMode = when {
    guest -> ReserveMode.LOGIN
    busy -> ReserveMode.SENDING
    reserved -> ReserveMode.RESERVED
    heldHere > 0 -> ReserveMode.HELD
    shelfCopies >= 1 -> ReserveMode.HOLD
    else -> ReserveMode.RESERVE
}

/**
 * The glass bar at the foot of the page, for a guest and for a window with no dock: a round button to borrow by tapping the book
 * (members) and the reserve button. (A member on a compact window has both in the dock instead, see [ActionDock].)
 */
@Composable
private fun ActionBar(reserve: ReserveAction, guest: Boolean, onCheckout: (() -> Unit)?, modifier: Modifier) {
    val c = MaterialTheme.shelfTap
    GlassSurface(modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xl), shape = CircleShape, fill = BAR_FILL) {
        Row(Modifier.padding(Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            if (onCheckout != null && !guest) {
                val description = stringResource(R.string.title_borrow_by_tap)
                Box(
                    Modifier.size(HeroSize.barButton).clip(CircleShape).background(c.surface).semantics { contentDescription = description }
                        .clickable(role = Role.Button, onClick = onCheckout),
                    contentAlignment = Alignment.Center,
                ) { LucideIcon(LucideIcons.MockupNfc, tint = c.ink, size = GlassSize.menuIcon) }
            }
            ReserveButton(reserve, Modifier.weight(1f).height(HeroSize.barButton), guest = guest)
        }
    }
}
