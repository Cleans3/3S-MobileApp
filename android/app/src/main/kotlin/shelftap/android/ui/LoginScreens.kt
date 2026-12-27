package shelftap.android.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import shelftap.android.data.TrustedAccount
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineStart
import androidx.compose.ui.unit.Density
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import shelftap.android.ui.theme.AdaptiveSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.nfc.TagReader
import shelftap.android.session.LogoutReason
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.LoginSize
import shelftap.android.ui.theme.Motion
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.shelfTap

private const val FORM_FILL = 0.92f // cards and chips over the page or the shelves
private const val FORM_EDGE = 0.9f
private const val OR_RULE_ALPHA = 0.12f
private const val CARD_BUTTON_FILL = 0.85f

// The books on the shelves of the login: widths and heights in dp and a palette, from the board (so every run draws the same shelves).
internal val BOOK_COLORS = listOf(0xFF8E5A3C, 0xFF2F4A44, 0xFFC9A66B, 0xFF6B6F7A, 0xFFB5452B, 0xFF3E3A36, 0xFFD8C9A8, 0xFF556B5A, 0xFFA3633F, 0xFF41506B).map { Color(it) }
internal val BOOK_WIDTHS = intArrayOf(22, 30, 18, 26, 34, 20, 28, 24, 16, 30, 22, 26)
internal val BOOK_HEIGHTS = intArrayOf(130, 112, 140, 100, 126, 144, 108, 132, 120, 104, 138, 116)
internal val PLANK = Color(0xFF8A7461)

/** The dark column of shelves on the left of a sign-in screen in a wide window (the boards `Mid*` and `Wide*` sign-in): rows of books to its full height. */
@Composable
internal fun ShelfColumn(modifier: Modifier = Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        drawRect(SHELF_DARK)
        val dp = density
        val rowHeight = 150f * dp
        val gap = 24f * dp
        var top = 40f * dp
        var shelf = 0
        while (top < size.height) {
            var x = 28f * dp
            var i = 0
            while (x < size.width - 28f * dp) {
                val w = BOOK_WIDTHS[(i + shelf * 3) % 12] * dp
                val h = BOOK_HEIGHTS[(i * 5 + shelf) % 12] * dp
                if (x + w > size.width - 28f * dp) break
                drawRoundRect(BOOK_COLORS[(i * 3 + shelf * 7) % 10], Offset(x, top + rowHeight - h), Size(w, h), CornerRadius(2f * dp))
                x += w + 4f * dp
                i++
            }
            drawRect(PLANK, Offset(28f * dp, top + rowHeight), Size(size.width - 56f * dp, 9f * dp))
            top += rowHeight + 9f * dp + gap
            shelf++
        }
    }
}

private val SHELF_DARK = Color(0xFF2A1F18)

/** The share of a wide sign-in screen that the column of shelves takes. */
private const val SIGN_IN_SHELF_SHARE = 0.45f

/**
 * The frame of a sign-in screen in a window from [shelf] wide: shelves of books on the left and, centred on the right, [content] at most
 * [AdaptiveSize.signInFormMax] wide (the boards `Mid*` and `Wide*` sign-in).
 */
@Composable
internal fun SignInSplitFrame(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize()) {
        ShelfColumn(Modifier.weight(SIGN_IN_SHELF_SHARE).fillMaxHeight())
        Box(Modifier.weight(1f - SIGN_IN_SHELF_SHARE).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = AdaptiveSize.signInFormMax)) { content() }
        }
    }
}

/** A sign-in screen in a narrow window as it is, in a wide one beside the shelves ([SignInSplitFrame]). */
@Composable
internal fun SignInFrame(content: @Composable (split: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= AdaptiveSize.signInSplitMin) {
            Box(Modifier.background(MaterialTheme.colorScheme.background)) { SignInSplitFrame { content(true) } }
        } else {
            content(false)
        }
    }
}

private const val GLASS_FILL = 0.6f // the share of the panel's own colour over the shelves it blurs
private const val GLASS_FILL_DARK = 0.8f // the books are bright against a dark panel: less than this and the grey text drops under 4.5:1
private const val GLASS_EDGE = 0.9f
private val PANEL_TOP = 96.dp // the shelves seen above the login panel, under the status bar
private val PULL_THRESHOLD = 64.dp
private val FLING_SPEED = 600.dp // a second: a flick this fast counts however short it was

/** What letting go of the pulled-down login does: back up, show the arrow, or leave. */
internal enum class Release { SETTLE, ARM, CLOSE }

/**
 * [pulled] pixels down, let go at [velocity] pixels a second (down is positive). A long enough pull or a flick down counts, a flick back up
 * takes it back. The first one that counts arms the arrow, the next one closes.
 */
internal fun releaseOf(pulled: Float, velocity: Float, threshold: Float, fling: Float, armed: Boolean): Release = when {
    pulled <= 0f || velocity <= -fling || (pulled < threshold && velocity < fling) -> Release.SETTLE
    armed -> Release.CLOSE
    else -> Release.ARM
}

/**
 * Moves the login panel with a drag that goes past the top of its content: [offset] pixels down now, [moveTo] moves it, and letting go
 * hands [release] the finger's speed. Dragging back up brings the panel up first and then scrolls the content.
 */
internal class PullDownConnection(private val offset: () -> Float, private val moveTo: (Float) -> Unit, private val release: (Float) -> Unit) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f || offset() <= 0f) return Offset.Zero
        val used = available.y.coerceAtLeast(-offset())
        moveTo(offset() + used)
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        moveTo(offset() + available.y) // what the content could not scroll
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (offset() <= 0f) return Velocity.Zero
        release(available.y)
        return available
    }
}

/**
 * The login, built to the board `Login`: a panel that comes up over the shelves (email, password with the eye, the login button, "or",
 * the card button split between the library card and the CCCD, and the way to a new account). The panel is frosted glass that follows a
 * pull down: pulling once shows an arrow at its top, pulling again (or the arrow, or back) leaves it: [onDismiss]. While there is more below, a pulsing arrow at the foot says so.
 * [onCccd] is null when no account on this phone is trusted for the CCCD login. [reason] says why the member was signed out.
 * The password lives in memory only: it is not saved with the screen's state.
 */
@Composable
fun LoginScreen(reason: LogoutReason?, onCard: () -> Unit, split: Boolean = false, onGuest: (() -> Unit)? = null, onRegister: (() -> Unit)? = null,
    onCccd: (() -> Unit)? = null,
    initialEmail: String = "", @StringRes notice: Int? = null, onForgot: ((String) -> Unit)? = null, onDismiss: () -> Unit = {},
    onStaff: (() -> Unit)? = null,
) {
    val vm = appViewModel { AuthViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    var email by rememberSaveable(initialEmail) { mutableStateOf(initialEmail) }
    var password by remember { mutableStateOf("") } // never saved to instance state
    val c = MaterialTheme.shelfTap
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val insets = LocalPageInsets.current

    var armed by rememberSaveable { mutableStateOf(false) } // pulled once: the next pull leaves
    val scrolled by remember { derivedStateOf { scroll.value > 0 } } // not scroll.value itself: that would recompose on every scrolled pixel
    LaunchedEffect(scrolled) { if (scrolled) armed = false }
    val tier = LocalEffectTier.current
    val dismiss by rememberUpdatedState(onDismiss)
    val density = LocalDensity.current
    val threshold = with(density) { PULL_THRESHOLD.toPx() }
    val fling = with(density) { FLING_SPEED.toPx() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelMin = (maxHeight - insets.top - PANEL_TOP).coerceAtLeast(0.dp)
        val panelShape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet)
        val height by rememberUpdatedState(constraints.maxHeight.toFloat())
        // How far down the panel is, in pixels. Read only inside graphicsLayer: a frame of a drag or of the slide neither recomposes nor lays out.
        var entered by rememberSaveable { mutableStateOf(false) }
        val pullY = remember { Animatable(if (!entered && !split && tier != EffectTier.LIGHT) height else 0f) }
        // The panel comes up by itself (the navigation does not slide this screen), after its first frame is composed, so none of the move is skipped.
        LaunchedEffect(Unit) {
            entered = true
            if (pullY.value > 0f) {
                withFrameNanos {}
                pullY.animateTo(0f, Motion.spec(tier, Motion.SCREEN_MS))
            }
        }
        val settle: AnimationSpec<Float> = if (tier == EffectTier.LIGHT) snap() else spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.5f)
        fun close(velocity: Float = 0f) = scope.launch {
            pullY.animateTo(height, settle, velocity)
            dismiss()
        }
        val pull = remember(threshold, fling, tier) {
            PullDownConnection(
                offset = { pullY.value },
                moveTo = { y -> scope.launch(start = CoroutineStart.UNDISPATCHED) { pullY.snapTo(y) } },
                release = { velocity ->
                    when (releaseOf(pullY.value, velocity, threshold, fling, armed)) {
                        Release.CLOSE -> close(velocity)
                        Release.ARM -> { armed = true; scope.launch { pullY.animateTo(0f, settle, velocity) } }
                        Release.SETTLE -> scope.launch { pullY.animateTo(0f, settle, velocity) }
                    }
                },
            )
        }
        val sheetTop: Density.() -> Int = { ((insets.top + PANEL_TOP).roundToPx() - scroll.value).coerceAtLeast(0) }
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = pullY.value }) {
        // The panel's glass is a sheet of its own under the content, no bigger than the screen: it follows the scroll up to the top. In it are
        // the shelves it covers, out of focus and counter-moved, so they stand where the sharp ones are while the panel moves over them.
        if (!split) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { translationY = sheetTop().toFloat(); shape = panelShape; clip = true }
                    .border(BorderStroke(Radius.hairline, c.edge.copy(alpha = GLASS_EDGE)), panelShape),
            ) {
                val still = Modifier.fillMaxSize().graphicsLayer { translationY = -(sheetTop() + pullY.value) }
                // A real blur needs Android 12; the light tier and older phones get the shelves drawn small and stretched.
                if (tier != EffectTier.LIGHT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) FrostedShelves(still) else SoftShelves(still)
                Box(Modifier.fillMaxSize().background(c.glass.copy(alpha = if (c.glass.luminance() < 0.5f) GLASS_FILL_DARK else GLASS_FILL)))
            }
        }
        Column(
            Modifier.fillMaxSize().then(if (split) Modifier else Modifier.nestedScroll(pull)).verticalScroll(scroll).padding(top = insets.top),
            verticalArrangement = if (split) Arrangement.Center else Arrangement.Top,
        ) {
            if (!split) Spacer(Modifier.height(PANEL_TOP))
            Column(
                Modifier.fillMaxWidth()
                    .then(if (split) Modifier else Modifier.heightIn(min = panelMin))
                    .padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.l, bottom = insets.bottom + Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                if (reason != null) SignedOutNotice(reason)
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(if (reason != null) R.string.login_again else R.string.login_action), style = ShelfTapText.detailTitle)
                    if (reason == null) Text(stringResource(R.string.login_subtitle), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                }
                IntegrityBanner()
                LabeledField(stringResource(R.string.login_email), email, { email = it }, keyboardType = KeyboardType.Email, enabled = !state.busy)
                LabeledField(stringResource(R.string.login_password), password, { password = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy)
                if (notice != null) {
                    Text(stringResource(notice), style = MaterialTheme.typography.bodyMedium, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                ErrorText(state.error, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (onForgot != null) TextAction(stringResource(R.string.login_forgot), onClick = { onForgot(email) }, modifier = Modifier.align(Alignment.End))
                PillAction(
                    stringResource(if (state.busy) R.string.login_busy else R.string.login_action), onClick = { vm.login(email, password) },
                    container = c.primary, ink = c.onPrimary, enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(), height = LoginSize.button,
                    description = stringResource(R.string.login_with_password), // the heading above is also "Login": two controls named alike confuse TalkBack
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                    Box(Modifier.weight(1f).height(Radius.hairline).background(c.ink.copy(alpha = OR_RULE_ALPHA)))
                    Text(stringResource(R.string.login_or), style = MaterialTheme.typography.labelMedium, color = c.ink2)
                    Box(Modifier.weight(1f).height(Radius.hairline).background(c.ink.copy(alpha = OR_RULE_ALPHA)))
                }
                CardSplitButton(onCard, onCccd, enabled = !state.busy)
                // Self-registration: email, a mailed code, then a password. The desk later checks the ID, which borrowing needs.
                if (onRegister != null) RegisterLine(onRegister)
                if (onStaff != null) TextAction(stringResource(R.string.staff_login_title), onClick = onStaff, modifier = Modifier.align(Alignment.CenterHorizontally))
                // With no menu beside the screen (a wide window), the way back to the catalog is here.
                if (split && onGuest != null) TextAction(stringResource(R.string.welcome_guest), onClick = onGuest, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
        if (scroll.canScrollForward) {
            MoreBelow(
                onClick = { scope.launch { scroll.animateScrollTo(scroll.maxValue) } },
                // In the corner, so it does not cover the line it points at.
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = Spacing.s, bottom = insets.bottom + Spacing.s),
            )
        }
        // Over the shelves just above the panel, so that showing it moves nothing. Drawn after the content, which would else take its taps.
        if (armed && !split) {
            CloseArrow({ close() }, Modifier.align(Alignment.TopCenter).offset { IntOffset(0, sheetTop() - (Spacing.touch + Spacing.xs).roundToPx()) })
        }
        }
    }
}

/** The arrow at the top of the login panel after one pull: the next pull, or a tap here, closes it. */
@Composable
private fun CloseArrow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    val label = stringResource(R.string.login_close)
    Box(
        modifier.size(Spacing.touch).clip(CircleShape).background(c.glass.copy(alpha = FORM_FILL))
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) { LucideIcon(LucideIcons.ChevronDown, tint = c.ink, size = Spacing.xl) }
}

private const val MORE_MS = 900
private val MORE_BOB = 4.dp

/** A pulsing arrow at the foot of the screen while part of the page is below it (it stands still on the light tier). */
@Composable
private fun MoreBelow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    val label = stringResource(R.string.login_more)
    val loop = if (LocalEffectTier.current != EffectTier.LIGHT) rememberInfiniteTransition(label = "more") else null
    val pulse = loop?.animateFloat(0f, 1f, infiniteRepeatable(tween(MORE_MS, easing = Motion.decelerate), RepeatMode.Reverse), label = "pulse")
    Box(
        modifier.graphicsLayer { val p = pulse?.value ?: 0f; translationY = MORE_BOB.toPx() * p; alpha = 1f - 0.3f * p }
            .size(Spacing.touch).clip(CircleShape).background(c.primary).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { LucideIcon(LucideIcons.ChevronDown, tint = c.onPrimary, size = Spacing.xl) }
}

/** One button split in the middle: the library card on the left and, for a phone with a trusted account, the CCCD on the right. */
@Composable
private fun CardSplitButton(onCard: () -> Unit, onCccd: (() -> Unit)?, enabled: Boolean) {
    val c = MaterialTheme.shelfTap
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(CircleShape).background(c.glass.copy(alpha = CARD_BUTTON_FILL))
            .border(BorderStroke(Radius.hairline, c.ink.copy(alpha = OR_RULE_ALPHA)), CircleShape),
    ) {
        SplitHalf(LucideIcons.MockupCatalog, R.string.login_split_card, R.string.login_with_card, onCard, enabled, Modifier.weight(1f))
        if (onCccd != null) {
            Box(Modifier.width(Radius.hairline).fillMaxHeight().background(c.ink.copy(alpha = OR_RULE_ALPHA)))
            SplitHalf(LucideIcons.IdCard, R.string.login_split_cccd, R.string.login_with_cccd, onCccd, enabled, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SplitHalf(icon: String, @StringRes label: Int, @StringRes description: Int, onClick: () -> Unit, enabled: Boolean, modifier: Modifier) {
    val c = MaterialTheme.shelfTap
    val spoken = stringResource(description)
    Row(
        modifier.heightIn(min = LoginSize.button).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }.padding(horizontal = Spacing.m, vertical = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, tint = c.ink, size = Spacing.l + Spacing.xs)
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = c.ink)
    }
}

/** "No account yet? Sign up now!", the whole line a link to the registration. */
@Composable
private fun RegisterLine(onClick: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val question = stringResource(R.string.login_no_account)
    val action = stringResource(R.string.login_register_now)
    Box(Modifier.fillMaxWidth().heightIn(min = Spacing.touch).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(
            buildAnnotatedString {
                append(question)
                append(" ")
                withStyle(SpanStyle(color = c.primary, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(action) }
            },
            style = MaterialTheme.typography.bodyLarge, color = c.ink, textAlign = TextAlign.Center,
        )
    }
}

private const val STAGE_RING_CYCLE_MS = 1800
private const val STAGE_BREATH_MS = 2400
private const val STAGE_PING_END = 1.35f
private const val STAGE_PING_ALPHA = 0.45f
private const val CARD_TILT = 8f // degrees: the library card leans left, the CCCD right

private val CARD_TEAL = Color(0xFF2F4A44)
private val CARD_CHIP = Color(0xFFC9A66B)

/** The drawing of a card, [face], tilted by [tilt] on two glass discs, with rings spreading while the phone waits; stronger discs while a card is being checked. */
@Composable
private fun CardStage(active: Boolean, tilt: Float, face: @Composable () -> Unit) {
    val c = MaterialTheme.shelfTap
    val tier = LocalEffectTier.current
    val loop = if (tier != EffectTier.LIGHT) rememberInfiniteTransition(label = "card") else null
    val phase = loop?.animateFloat(0f, 1f, infiniteRepeatable(tween(STAGE_RING_CYCLE_MS, easing = LinearEasing)), label = "ping")
    val breath = loop?.animateFloat(1f, 1.04f, infiniteRepeatable(tween(STAGE_BREATH_MS / 2, easing = Motion.decelerate), RepeatMode.Reverse), label = "breath")
    Box(Modifier.size(LoginSize.stage).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(c.glass.copy(alpha = if (active) 0.55f else 0.35f))
                .border(BorderStroke(Radius.hairline, c.edge.copy(alpha = FORM_EDGE)), CircleShape),
        )
        Box(
            Modifier.size(LoginSize.disc).clip(CircleShape).background(c.glass.copy(alpha = if (active) 0.8f else 0.55f))
                .border(BorderStroke(Radius.hairline, c.edge.copy(alpha = 0.95f)), CircleShape),
        )
        if (phase != null) {
            Canvas(Modifier.size(LoginSize.disc)) {
                val edge = size.minDimension / 2
                for (k in 0..1) {
                    val t = (phase.value + k * 0.5f) % 1f
                    drawCircle(CARD_TEAL.copy(alpha = STAGE_PING_ALPHA * (1f - t)), radius = edge * (1f + (STAGE_PING_END - 1f) * t), style = Stroke(2f * density))
                }
            }
        }
        Box(
            Modifier.graphicsLayer { val s = breath?.value ?: 1f; scaleX = s; scaleY = s; rotationZ = tilt }
                .shadow(Spacing.xl, RoundedCornerShape(Radius.tile), ambientColor = CARD_TEAL, spotColor = CARD_TEAL),
        ) { face() }
    }
}

@Composable
private fun LibraryCardFace() {
    Box(Modifier.size(LoginSize.cardWidth, LoginSize.cardHeight).clip(RoundedCornerShape(Radius.tile)).background(CARD_TEAL).padding(Spacing.m)) {
        Text(stringResource(R.string.app_name), color = Color.White, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), modifier = Modifier.align(Alignment.TopStart))
        Box(Modifier.align(Alignment.BottomStart).size(30.dp, 22.dp).clip(RoundedCornerShape(5.dp)).background(CARD_CHIP))
        Text(stringResource(R.string.card_illustration_name), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** Sends the member back to the password login: on both card screens, and under the "no NFC" message. */
@Composable
private fun PasswordLoginButton(onClick: () -> Unit) {
    val c = MaterialTheme.shelfTap
    PillAction(
        stringResource(R.string.login_with_password), onClick = onClick, container = c.primary, ink = c.onPrimary,
        height = LoginSize.button, icon = LucideIcons.Undo2,
    )
}

/**
 * The login with a library card, built to the board `CardLogin`: how to hold the card, the drawing, three steps that follow what happens
 * (the card is read, the library checks it, signed in: a successful login leaves this screen) and the way back to the password.
 */
@Composable
fun CardLoginScreen(onBack: () -> Unit) {
    val vm = appViewModel { AuthViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    // With no NFC (or NFC off) the gate shows only its message, so the way back to the password login is offered there too.
    NfcGate(leave = { PasswordLoginButton(onBack) }) {
        NfcReaderEffect(TagReader.CARD_FLAGS) { vm.cardTapped(it) }
        CardLoginContent(busy = state.busy, error = state.error, onBack = onBack)
    }
}

/**
 * The login with a chip CCCD (API.md "CCCD login"), laid out like the card login: the member picks one of the accounts this phone
 * trusts, then holds the card to the phone, and the chip is opened with the CAN stored for that account. There is nothing to type.
 */
@Composable
fun CccdLoginScreen(accounts: List<TrustedAccount>, onBack: () -> Unit) {
    val vm = appViewModel { AuthViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = accounts.firstOrNull { it.memberId == pickedId } ?: accounts.firstOrNull() // the last one used comes first
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    val removing = accounts.firstOrNull { it.memberId == removingId }
    if (removing != null) {
        RemoveAccountDialog(removing.fullName, onDismiss = { removingId = null }, onConfirm = { vm.forgetTrusted(removing.memberId); removingId = null })
    }
    NfcGate(leave = { PasswordLoginButton(onBack) }) {
        // A card held to the phone while the question is up signs nobody in.
        NfcReaderEffect(TagReader.CARD_FLAGS) { tag -> if (removingId == null) picked?.let { vm.cccdTapped(tag, it) } }
        CardTapContent(
            title = R.string.cccd_title, subtitle = if (accounts.isEmpty()) R.string.cccd_no_accounts else R.string.cccd_subtitle,
            busy = state.busy, error = state.error, onPassword = onBack, tilt = CARD_TILT, face = { CccdFace() },
        ) {
            AccountPicker(accounts, picked?.memberId, enabled = !state.busy, onPick = { pickedId = it }, onRemove = { removingId = it })
        }
    }
}

/** The trusted accounts by name, one of them picked; each can be taken off this phone. */
@Composable
internal fun AccountPicker(accounts: List<TrustedAccount>, pickedId: String?, enabled: Boolean, onPick: (String) -> Unit, onRemove: (String) -> Unit) {
    val c = MaterialTheme.shelfTap
    val shape = RoundedCornerShape(Radius.banner)
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        accounts.forEach { account ->
            val on = account.memberId == pickedId
            Row(
                Modifier.fillMaxWidth().clip(shape).background(c.glass.copy(alpha = FORM_FILL))
                    .border(BorderStroke(Radius.hairline, if (on) c.primary else c.ink.copy(alpha = OR_RULE_ALPHA)), shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = Spacing.touch)
                        .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onPick(account.memberId) }
                        .padding(start = Spacing.l, top = Spacing.s, bottom = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    RadioButton(selected = on, onClick = null, enabled = enabled)
                    Text(account.fullName, style = MaterialTheme.typography.titleSmall, color = c.ink)
                }
                val label = stringResource(R.string.cccd_remove, account.fullName)
                Box(
                    Modifier.size(Spacing.touch).clip(CircleShape).clickable(enabled = enabled, role = Role.Button) { onRemove(account.memberId) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) { LucideIcon(LucideIcons.X, tint = c.ink2, size = Spacing.l + Spacing.xs) }
            }
        }
    }
}

@Composable
private fun RemoveAccountDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.cccd_remove_ask, name)) },
        text = { Text(stringResource(R.string.cccd_remove_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.cccd_remove_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** What the card login shows, apart from reading the card (so it can be drawn where there is no NFC). */
@Composable
internal fun CardLoginContent(busy: Boolean, error: UiText?, onBack: () -> Unit) {
    CardTapContent(R.string.card_title, R.string.card_subtitle, busy, error, onPassword = onBack, tilt = -CARD_TILT, face = { LibraryCardFace() })
}

/** The one layout of the two card logins; [extra] sits between the words and the drawing. */
@Composable
private fun CardTapContent(
    @StringRes title: Int, @StringRes subtitle: Int, busy: Boolean, error: UiText?, onPassword: () -> Unit, tilt: Float,
    face: @Composable () -> Unit, extra: @Composable () -> Unit = {},
) {
    val c = MaterialTheme.shelfTap
    // The content scrolls; the way to the password login (the only way to trust an account) and the error stay on screen.
    Column(Modifier.fillMaxSize().padding(pagePadding(top = BelowBand)).padding(horizontal = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
            Text(stringResource(title), style = ShelfTapText.detailTitle)
            Text(stringResource(subtitle), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        }
        Spacer(Modifier.height(Spacing.l))
        extra()
        Spacer(Modifier.height(Spacing.l))
        CardStage(active = busy, tilt = tilt, face = face)
        Spacer(Modifier.height(Spacing.xl))
        // The steps follow what is happening: waiting for the card, then the library checking it.
        val steps = listOf(R.string.card_step_read, R.string.card_step_verify, R.string.card_step_done)
        val current = if (busy) 1 else 0
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.xs).clip(RoundedCornerShape(Radius.banner)).background(c.glass.copy(alpha = 0.7f))
                .border(BorderStroke(Radius.hairline, c.edge.copy(alpha = FORM_EDGE)), RoundedCornerShape(Radius.banner))
                .padding(horizontal = Spacing.l + Spacing.xs / 2, vertical = Spacing.l).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            steps.forEachIndexed { i, label -> StepRow(stringResource(label), done = i < current, current = i == current && i < steps.lastIndex) }
        }
    }
        ErrorText(error, Modifier.padding(top = Spacing.s).semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(Spacing.s))
        PasswordLoginButton(onPassword)
        Spacer(Modifier.height(Spacing.m))
    }
}

@Composable
private fun StepRow(label: String, done: Boolean, current: Boolean) {
    val c = MaterialTheme.shelfTap
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Box(
            Modifier.size(Spacing.xl).clip(CircleShape)
                .background(if (done) okFill else if (current) c.surface else c.ink.copy(alpha = 0.08f))
                .then(if (current) Modifier.border(BorderStroke(Spacing.xs / 2, c.ink), CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) { if (done) LucideIcon(LucideIcons.Check, tint = Color.White, size = Spacing.m + Spacing.xs / 2) }
        Text(
            if (current) "$label…" else label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (current) FontWeight.Bold else FontWeight.Medium),
            color = if (done || current) c.ink else c.ink3,
        )
    }
}
