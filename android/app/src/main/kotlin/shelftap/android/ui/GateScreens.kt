package shelftap.android.ui

import androidx.activity.compose.LocalActivity
import shelftap.android.api.ErrorCode
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import java.time.Instant
import androidx.compose.ui.autofill.ContentType
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import shelftap.android.ui.theme.AdaptiveSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.data.Repository
import shelftap.android.security.BiometricLock
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.GateSize
import shelftap.android.ui.theme.LoginSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.shelfTap

private const val CARD_FILL = 0.92f // the board's 0.62 to 0.7 sits on a blur; with none the card must stay readable
private const val BLUR_CARD_FILL = 0.66f // the card's fill when it blurs what is behind it (the board's value)
private const val LOCK_BLUR_CARD_FILL = 0.55f
private const val LOCK_VEIL_BLURRED = 0.35f // the board veils the blurred blocks at 0.35
private val CARD_BLUR = 24.dp // `blur(24px)` of the boards' glass cards
private val BLOCKS_BLUR = 18.dp // the lock's blocks behind the card
private const val CARD_SATURATION = 1.2f

/**
 * The glass of the gate cards. On the full tier (Android 17 and later) a card blurs what is behind it, as the boards' `backdrop-filter` does: the
 * screen's decorative backdrop records itself into the returned [BackdropState] and the card draws that recording again, blurred, under its fill.
 * On the other tiers this is null and the card keeps its nearly opaque fill (plan section 7: no screen-sized blur on the medium and light tiers).
 */
@Composable
internal fun rememberGateGlass(): BackdropState? {
    val blurs = LocalEffectTier.current == EffectTier.FULL && android.os.Build.VERSION.SDK_INT >= 31
    val state = rememberBackdrop()
    state.enabled = blurs
    return if (blurs) state else null
}
private const val CARD_EDGE = 0.9f
private const val CHIP_FILL = 0.7f
private const val DARK_BLOB_ALPHA = 0.35f
private val BLOB_TAN = Color(0xFFD7C39A)
private val BLOB_SAGE = Color(0xFFB9C7BF)

/**
 * Two soft patches of colour behind the top of a screen (the boards' tan and sage circles, blurred there): drawn as radial gradients that
 * fade out at their edge, which costs no blur. Dimmer on a dark page. Decorative.
 */
@Composable
internal fun SoftBackdrop(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scale = if (dark) DARK_BLOB_ALPHA else 1f
    Canvas(modifier.clearAndSetSemantics {}) {
        fun blob(color: Color, centre: Offset, radius: Float) =
            drawCircle(Brush.radialGradient(0f to color.copy(alpha = scale), 0.6f to color.copy(alpha = scale * 0.7f), 1f to Color.Transparent, center = centre, radius = radius), radius, centre)
        val d = density
        blob(BLOB_TAN, Offset((-80f + 160f) * d, (-60f + 160f) * d), 230f * d)
        blob(BLOB_SAGE, Offset(size.width + (90f - 130f) * d, (80f + 130f) * d), 190f * d)
    }
}

/** The glass card the three screens share: rounded 34 dp, an edge, a soft shadow. */
@Composable
internal fun GateCard(modifier: Modifier = Modifier, fill: Float = CARD_FILL, backdrop: BackdropState? = null, content: @Composable () -> Unit) {
    val c = MaterialTheme.shelfTap
    val shape = RoundedCornerShape(Radius.sheet)
    val blurPx = with(androidx.compose.ui.platform.LocalDensity.current) { CARD_BLUR.toPx() }
    Column(
        modifier.fillMaxWidth().shadow(Spacing.xl, shape, ambientColor = c.ink.copy(alpha = 0.16f), spotColor = c.ink.copy(alpha = 0.16f))
            .clip(shape)
            .then(if (backdrop != null) Modifier.backdropBlur(backdrop, blurPx, CARD_SATURATION, Color.Transparent) else Modifier)
            .background(c.glass.copy(alpha = if (backdrop != null) fill.coerceAtMost(BLUR_CARD_FILL) else fill)).border(BorderStroke(Radius.hairline, c.edge.copy(alpha = CARD_EDGE)), shape)
            .padding(horizontal = Spacing.l + Spacing.xs + Spacing.xs / 2, vertical = Spacing.xl + Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2),
    ) { content() }
}

/** The round white badge with an icon on top of a status card. */
@Composable
private fun GateBadge(icon: String, tint: androidx.compose.ui.graphics.Color? = null) {
    val c = MaterialTheme.shelfTap
    Box(Modifier.size(GateSize.badge).shadow(Spacing.m, CircleShape).clip(CircleShape).background(c.surface).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        LucideIcon(icon, tint = tint ?: c.ink, size = GateSize.badgeIcon)
    }
}

class PasswordViewModel(private val repo: Repository, private val forced: Boolean = false) : ViewModel() {
    data class UiState(
        val busy: Boolean = false,
        val error: UiText? = null,
        val done: Boolean = false,
        /** The email code was sent: the code field and the save button show. */
        val codeSent: Boolean = false,
        /** Seconds until "send again" works. */
        val resendIn: Int = 0,
        /** The 10-day rule: the instant a change is allowed again, or null when it is allowed now. */
        val blockedUntil: Instant? = null,
        val email: String = "",
        /** A card session asked for a code: it needs the password first. */
        val stepUp: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val timer = ResendTimer(viewModelScope) { left -> _state.update { it.copy(resendIn = left) } }

    init {
        // The first change after the library issued the password is exempt from the 10-day rule, so only the Account page asks.
        if (!forced) {
            viewModelScope.launch {
                try {
                    val me = repo.me()
                    _state.update { it.copy(blockedUntil = passwordChangeBlockedUntil(me.nextPasswordChangeAt), email = me.email) }
                } catch (_: ApiException) {
                    // Offline: the server enforces the rule when the code is asked for.
                }
            }
        }
    }

    /** Asks the server to mail a code (also "send again"). */
    fun sendCode() = op {
        try {
            val sent = repo.sendPasswordCode()
            _state.update { it.copy(codeSent = true) }
            timer.start(sent.resendAfter)
        } catch (e: ApiException.Http) {
            when {
                e.code == ErrorCode.STEP_UP_REQUIRED -> _state.update { it.copy(stepUp = true) }
                e.code == ErrorCode.PASSWORD_CHANGE_TOO_SOON && parseInstantOrNull(e.nextAllowedAt) != null ->
                    _state.update { it.copy(blockedUntil = parseInstantOrNull(e.nextAllowedAt)) }
                e.code == ErrorCode.RATE_LIMITED -> {
                    e.retryAfterSeconds?.let(timer::startAfter)
                    throw e
                }
                else -> throw e
            }
        }
    }

    fun change(current: String, new: String, code: String) = op {
        try {
            repo.changePassword(current, new, code)
            timer.stop()
            _state.update { it.copy(done = true) }
        } catch (e: ApiException.Http) {
            when {
                e.code == ErrorCode.CODE_EXPIRED || (e.code == ErrorCode.CODE_INVALID && e.attemptsLeft == 0) -> {
                    timer.stop() // the code is spent: "send again" is open at once
                    throw e
                }
                e.code == ErrorCode.PASSWORD_CHANGE_TOO_SOON && parseInstantOrNull(e.nextAllowedAt) != null ->
                    _state.update { it.copy(blockedUntil = parseInstantOrNull(e.nextAllowedAt)) }
                else -> throw e
            }
        }
    }

    /** The card session now holds a password login: ask for the code again. */
    fun stepUpDone() {
        _state.update { it.copy(stepUp = false) }
        sendCode()
    }

    fun stepUpDismissed() = _state.update { it.copy(stepUp = false) }

    private fun op(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
                _state.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.userMessage()) }
            }
        }
    }
}

/** What the password page needs to draw, apart from the three or four fields it keeps itself. */
internal data class PasswordUi(
    val busy: Boolean = false,
    val error: UiText? = null,
    val codeSent: Boolean = false,
    val resendIn: Int = 0,
    /** The date the 10-day rule opens ("dd/MM/yyyy"), when it is closed now. */
    val blockedUntil: String? = null,
)

/**
 * Changing the password, built to the board `ChangePassword`: [forced] (the first sign-in with the password the library issued) says so in a
 * chip and a headline; the fields sit on a glass card with the rules ticking off as they hold. A change needs a code mailed to the member's
 * email (also the first one) and, from the Account page, at least 10 days since the last change. Changing it ends the member's other sessions.
 * Passwords and the code are kept in memory only.
 */
@Composable
fun ChangePasswordScreen(forced: Boolean, onDone: () -> Unit) {
    val vm = appViewModel(key = if (forced) "password-forced" else "password") { PasswordViewModel(it.repository, forced) }
    val state by vm.state.collectAsStateWithLifecycle()
    val session = LocalContainer.current.session
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.done) { if (state.done) onDone() }
    if (state.stepUp) StepUpDialog(defaultEmail = state.email, onDismiss = vm::stepUpDismissed, onDone = vm::stepUpDone)
    val ui = PasswordUi(state.busy, state.error, state.codeSent, state.resendIn, state.blockedUntil?.let { formatDay(it) })
    // The first-login password change is a sign-in screen: in a wide window it is the form beside the shelves, like the login.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = forced && maxWidth >= AdaptiveSize.signInSplitMin
        val content: @Composable () -> Unit = {
            ChangePasswordContent(forced, ui, onSendCode = vm::sendCode, onSave = vm::change, onLogout = { scope.launch { session.logout() } }, split = split)
        }
        if (split) SignInSplitFrame(content) else content()
    }
}

/** What the password screen draws and the fields it keeps (in memory only), apart from the model that talks to the server. */
@Composable
internal fun ChangePasswordContent(
    forced: Boolean, ui: PasswordUi, onSendCode: () -> Unit, onSave: (current: String, new: String, code: String) -> Unit, onLogout: () -> Unit, split: Boolean = false,
) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val c = MaterialTheme.shelfTap

    val longEnough = isPasswordLongEnough(new)
    val differs = new.isNotEmpty() && new != current
    val same = passwordsMatch(new, again)
    val valid = isPasswordChangeValid(current, new, again)
    val blocked = ui.blockedUntil != null && !forced
    val fieldsOn = !ui.busy && !blocked

    val glass = if (split) null else rememberGateGlass() // beside the shelves ([split]) the card has no backdrop of its own to blur
    Box(Modifier.fillMaxSize()) {
        if (!split) SoftBackdrop(Modifier.fillMaxWidth().height(GateSize.backdrop).then(if (glass != null) Modifier.recordBackdrop(glass) else Modifier))
        Column(
            // Under the account the page sits below the top bar (pagePadding). The first-login screen is drawn on its own, with no bar and no
            // page insets: it clears the status bar and the navigation bar itself, so its chip is not under the clock and its sign-out not
            // on the gesture bar.
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .then(if (forced) Modifier.systemBarsPadding().padding(top = Spacing.l, bottom = Spacing.s) else Modifier.padding(pagePadding(vertical = BelowBand)))
                .padding(horizontal = Spacing.l),
            verticalArrangement = if (split) Arrangement.Center else Arrangement.Top,
        ) {
            Column(Modifier.padding(horizontal = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                if (forced) {
                    Text(
                        stringResource(R.string.pw_first_login), style = MaterialTheme.typography.labelMedium, color = c.ink2,
                        modifier = Modifier.clip(CircleShape).background(c.glass.copy(alpha = CHIP_FILL)).padding(horizontal = Spacing.m, vertical = Spacing.xs + Spacing.xs / 2),
                    )
                }
                // Under the account the top bar names the page; the first-login screen has no bar and keeps its title.
                if (forced) Text(stringResource(R.string.pw_forced_title), style = ShelfTapText.detailTitle)
                Text(stringResource(if (forced) R.string.pw_forced_body else R.string.pw_body), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
            }
            Spacer(Modifier.height(if (split) Spacing.l else Spacing.xl + Spacing.m))
            GateCard(backdrop = glass) {
                if (blocked) {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.pw_blocked, ui.blockedUntil.orEmpty()), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.pw_blocked_body), style = MaterialTheme.typography.bodySmall, color = c.ink2)
                    }
                }
                LabeledField(stringResource(if (forced) R.string.pw_current_issued else R.string.pw_current), current, { current = it }, keyboardType = KeyboardType.Password, password = true, enabled = fieldsOn)
                LabeledField(stringResource(R.string.pw_new), new, { new = it }, keyboardType = KeyboardType.Password, password = true, enabled = fieldsOn, placeholder = stringResource(R.string.pw_new_hint))
                LabeledField(stringResource(R.string.pw_again), again, { again = it }, keyboardType = KeyboardType.Password, password = true, enabled = fieldsOn, placeholder = stringResource(R.string.pw_again_hint))
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    RuleRow(stringResource(R.string.pw_rule_length, MIN_PASSWORD), longEnough)
                    RuleRow(stringResource(R.string.pw_rule_differs), differs)
                    RuleRow(stringResource(R.string.pw_rule_same), same)
                }
                if (!blocked) {
                    Text(
                        stringResource(if (ui.codeSent) R.string.pw_code_sent else R.string.pw_code_info), style = MaterialTheme.typography.bodySmall, color = c.ink2,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (ui.codeSent && !blocked) {
                    LabeledField(
                        stringResource(R.string.code_label), code, { code = codeDigits(it) }, keyboardType = KeyboardType.Number, enabled = !ui.busy,
                        placeholder = stringResource(R.string.code_hint), autofill = ContentType.SmsOtpCode,
                    )
                }
                ErrorText(ui.error)
                if (ui.codeSent && !blocked) {
                    PillAction(
                        stringResource(if (ui.busy) R.string.pw_saving else R.string.pw_save), onClick = { onSave(current, new, code) },
                        container = c.primary, ink = c.onPrimary, enabled = !ui.busy && valid && code.length == CODE_LENGTH, height = LoginSize.button,
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ResendAction(ui.resendIn, enabled = !ui.busy && valid, onResend = onSendCode) }
                } else {
                    PillAction(
                        stringResource(if (ui.busy) R.string.pw_sending_code else R.string.pw_send_code), onClick = onSendCode,
                        container = c.primary, ink = c.onPrimary, enabled = !ui.busy && !blocked && valid, height = LoginSize.button,
                    )
                }
            }
            if (forced) TextAction(stringResource(R.string.action_logout), onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}

/** "Send the code again": a quiet button, or the seconds left while the server does not allow another. */
@Composable
internal fun ResendAction(resendIn: Int, enabled: Boolean, onResend: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    if (resendIn > 0) {
        Box(modifier.heightIn(min = Spacing.touch).padding(horizontal = Spacing.l), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.code_resend_wait, resendIn), style = MaterialTheme.typography.bodyMedium, color = c.ink3, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    } else {
        TextAction(stringResource(R.string.code_resend), onClick = { if (enabled) onResend() }, modifier = modifier, ink = if (enabled) c.ink else c.ink3)
    }
}

/** One rule of a new password: a dot that turns into a green tick when the rule holds (said in words too, not only by colour). */
@Composable
internal fun RuleRow(label: String, ok: Boolean) {
    val c = MaterialTheme.shelfTap
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
        Box(Modifier.size(Spacing.l + Spacing.xs).clip(CircleShape).background(if (ok) okFill else c.ink.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
            if (ok) LucideIcon(LucideIcons.Check, tint = Color.White, size = Spacing.m)
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.ink2)
    }
}

/** The blocks of a home screen that show, blurred, behind the lock (decorative): a search pill, a banner and three cards, from the board. */
@Composable
private fun LockedBackdrop(modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    Column(modifier.clearAndSetSemantics {}.padding(horizontal = Spacing.xl - Spacing.xs, vertical = Spacing.xl * 5), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        Box(Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(c.surface))
        Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(Radius.banner)).background(Color(0xFF2F4A44)))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            for (color in listOf(Color(0xFFC9A66B), Color(0xFFB5452B), Color(0xFF3E3A36))) {
                Box(Modifier.size(132.dp, 196.dp).clip(RoundedCornerShape(Radius.card)).background(color))
            }
        }
    }
}

/**
 * The lock, built to the board `Lock`: the app's home blocks behind a veil, and a glass card that says it is locked, with the button
 * that asks for the biometric again (it is asked once on its own), a way to sign out, and what a changed fingerprint does.
 */
@Composable
fun LockScreen() {
    val session = LocalContainer.current.session
    val activity = LocalActivity.current as FragmentActivity
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.lock_title)
    val cancelLabel = stringResource(R.string.action_cancel)
    var error by remember { mutableStateOf<String?>(null) }
    val unlock: () -> Unit = {
        error = null
        scope.launch {
            session.unlock { cipher ->
                BiometricLock.authenticate(activity, cipher, title = title, cancelLabel = cancelLabel, onError = { error = it })
            }
        }
    }
    LaunchedEffect(Unit) { unlock() }
    LockContent(onUnlock = unlock, onLogout = { scope.launch { session.logout() } }, error = error)
}

@Composable
internal fun LockContent(onUnlock: () -> Unit, onLogout: () -> Unit, error: String? = null) {
    val c = MaterialTheme.shelfTap
    val glass = rememberGateGlass()
    val blocksBlurPx = with(androidx.compose.ui.platform.LocalDensity.current) { BLOCKS_BLUR.toPx() }
    Box(Modifier.fillMaxSize()) {
        if (glass != null) {
            // The blocks are blurred where they show (as the board blurs them) and recorded sharp, so the card blurs them its own way.
            Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(blocksBlurPx, blocksBlurPx, TileMode.Clamp) }.recordBackdrop(glass)) { LockedBackdrop(Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = LOCK_VEIL_BLURRED)))
        } else {
            LockedBackdrop(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = LOCK_VEIL)))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(horizontal = Spacing.xl), verticalArrangement = Arrangement.Center) {
            GateCard(fill = if (glass != null) LOCK_BLUR_CARD_FILL else LOCK_CARD_FILL, backdrop = glass) {
                GateBadge(LucideIcons.Lock)
                Text(stringResource(R.string.lock_locked_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.lock_body), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                PillAction(stringResource(R.string.lock_unlock), onClick = onUnlock, container = c.primary, ink = c.onPrimary, height = LoginSize.button, icon = LucideIcons.Fingerprint)
                TextAction(stringResource(R.string.action_logout), onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally), ink = c.ink2)
            }
            Text(
                stringResource(R.string.lock_footnote), style = MaterialTheme.typography.bodySmall, color = c.ink2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xl),
            )
        }
    }
}

private const val LOCK_CARD_FILL = 0.98f // the blocks behind the lock must not show through the card
private const val LOCK_VEIL = 0.72f // the board blurs the blocks and veils them at 0.35; with no blur they are hidden more

/**
 * Shown when the server could not be reached at start-up: the cause, a retry that says what it is doing and how many times it has failed,
 * a way to search the catalog saved on the phone ([onBrowse]), and a way to sign out. Not shown, because the app does not have it yet: the
 * promise to retry by itself.
 */
@Composable
fun OfflineScreen(onBrowse: () -> Unit) {
    val session = LocalContainer.current.session
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    OfflineContent(
        busy, tries,
        onRetry = {
            busy = true
            scope.launch {
                try { session.restore() } finally { busy = false; tries += 1 } // if it worked this screen is gone; if not, the count says so
            }
        },
        onLogout = { scope.launch { session.logout() } },
        onBrowse = onBrowse,
    )
}

@Composable
internal fun OfflineContent(busy: Boolean, tries: Int, onRetry: () -> Unit, onLogout: () -> Unit, onBrowse: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val glass = rememberGateGlass()
    Box(Modifier.fillMaxSize()) {
        SoftBackdrop(Modifier.fillMaxWidth().height(GateSize.backdrop).then(if (glass != null) Modifier.recordBackdrop(glass) else Modifier))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(horizontal = Spacing.l), verticalArrangement = Arrangement.Center) {
            GateCard(backdrop = glass) {
                GateBadge(LucideIcons.WifiOff, tint = c.danger)
                Text(stringResource(R.string.offline_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.offline_body), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                if (tries > 0) {
                    Text(
                        stringResource(R.string.offline_still, tries), style = MaterialTheme.typography.labelLarge, color = c.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                PillAction(
                    stringResource(if (busy) R.string.offline_trying else R.string.action_retry), onClick = onRetry, enabled = !busy, height = LoginSize.button,
                    container = c.primary, ink = c.onPrimary,
                )
                TextAction(stringResource(R.string.offline_search), onClick = onBrowse, modifier = Modifier.align(Alignment.CenterHorizontally), ink = c.primary)
                TextAction(stringResource(R.string.action_logout), onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally), ink = c.ink2)
            }
        }
    }
}
