package shelftap.android.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import shelftap.android.ui.theme.LoginSize
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import shelftap.android.ui.theme.GlassSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.shelfTap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import shelftap.android.R
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideMorphs
import shelftap.android.ui.icons.MorphIcon
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.Motion
import shelftap.android.ui.theme.pressScale
import shelftap.android.ui.theme.CoverSize
import shelftap.android.ui.theme.Spacing

/** Nothing to show, and what to do about it (plan §5.4: the empty state of every list). */
@Composable
fun EmptyState(@StringRes title: Int, @StringRes hint: Int? = null, modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.padding(Spacing.xl), contentAlignment = Alignment.Center) {
        Column(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            hint?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
        }
    }
}

/**
 * A failed load with a way forward. [offline] (no connection) is told apart from a server answer, because the next
 * step differs: check the network, or try again later. The message is announced when it appears.
 */
@Composable
fun ErrorState(message: UiText, offline: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.padding(Spacing.xl), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Column(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (offline) Text(stringResource(R.string.state_offline_title), style = MaterialTheme.typography.titleMedium)
                Text(message.asString(), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            PrimaryButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
        }
    }
}

/**
 * Compact inline error banner shown above existing content when a refresh or secondary call fails,
 * keeping cached data visible while giving the member a clear message and a retry control.
 */
@Composable
fun ErrorBanner(
    message: UiText,
    offline: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.shelfTap
    val shape = RoundedCornerShape(Radius.card)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.dangerBg)
            .padding(horizontal = Spacing.l, vertical = Spacing.m)
            .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        LucideIcon(
            if (offline) shelftap.android.ui.icons.LucideIcons.WifiOff else shelftap.android.ui.icons.LucideIcons.CircleAlert,
            tint = c.danger,
            size = Spacing.l + Spacing.xs,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            if (offline) Text(stringResource(R.string.state_offline_title), style = MaterialTheme.typography.labelLarge, color = c.danger)
            Text(message.asString(), style = MaterialTheme.typography.bodySmall, color = c.danger)
        }
        if (onRetry != null) {
            TextAction(stringResource(R.string.action_retry), onClick = onRetry, ink = c.danger)
        }
    }
}

/** The dimmest point of the skeleton pulse. */
private const val SKELETON_LOW_ALPHA = 0.55f

/**
 * Placeholder rows with the same cover size as the real rows, so the list does not jump when data arrives. Static
 * (no shimmer): it costs no animation frames on a low-end phone. TalkBack reads one "Loading" for the whole block.
 */
@Composable
fun SkeletonList(rows: Int = 6, modifier: Modifier = Modifier, padded: Boolean = true) {
    val loading = stringResource(R.string.state_loading)
    val block = MaterialTheme.colorScheme.surfaceVariant
    val shape = MaterialTheme.shapes.extraSmall
    // The blocks breathe (1.2 s) on the full and medium tiers; still on the light tier. The loop ends when the skeleton leaves the screen.
    val tier = LocalEffectTier.current
    val pulse = if (tier == EffectTier.LIGHT) null else rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 1f, targetValue = SKELETON_LOW_ALPHA,
        animationSpec = infiniteRepeatable(tween(Motion.PULSE_MS, easing = LinearEasing), RepeatMode.Reverse), label = "pulse",
    )
    Column(
        modifier.then(if (padded) Modifier.padding(pagePadding(top = BelowBand)) else Modifier).graphicsLayer { alpha = pulse?.value ?: 1f }.clearAndSetSemantics { contentDescription = loading; liveRegion = LiveRegionMode.Polite },
    ) {
        repeat(rows) {
            Row(Modifier.fillMaxWidth().padding(Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Box(Modifier.size(width = CoverSize.rowWidth, height = CoverSize.rowHeight).background(block, shape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Box(Modifier.fillMaxWidth(0.7f).height(Spacing.l).background(block, shape))
                    Box(Modifier.fillMaxWidth(0.45f).height(Spacing.m).background(block, shape))
                    Box(Modifier.fillMaxWidth(0.3f).height(Spacing.m).background(block, shape))
                }
            }
        }
    }
}

/** A password field with a show/hide eye. The eye morphs to the crossed eye; the shown state is never saved. */
@Composable
fun PasswordField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    val description = stringResource(if (shown) R.string.password_hide else R.string.password_show)
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = modifier,
        trailingIcon = {
            IconButton(onClick = { shown = !shown }, modifier = Modifier.semantics { contentDescription = description }) {
                MorphIcon(LucideMorphs.EyeToEyeOff, toEnd = shown)
            }
        },
    )
}

/** The magnifier in a search field; once there is text it morphs to a cross that clears the field. */
@Composable
fun SearchTrailingIcon(hasText: Boolean, onClear: () -> Unit) {
    val description = stringResource(R.string.search_clear)
    Box(
        Modifier.size(Spacing.touch).then(
            if (hasText) Modifier.semantics { contentDescription = description }.pressable(CircleShape, onClear, shrink = false) else Modifier.clearAndSetSemantics {},
        ),
        contentAlignment = Alignment.Center,
    ) { MorphIcon(LucideMorphs.SearchToX, toEnd = hasText) }
}

/** A figure with its label above it, on a tile (the two above the loans in the board). */
@Composable
fun StatTile(
    label: String, value: String, modifier: Modifier = Modifier,
    container: Color = MaterialTheme.shelfTap.surface, labelColor: Color = MaterialTheme.shelfTap.ink3, valueColor: Color = MaterialTheme.shelfTap.ink,
) {
    Column(modifier.clip(RoundedCornerShape(Radius.stat)).background(container).padding(Spacing.m + Spacing.xs / 2), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
        Text(label, style = ShelfTapText.statLabel, color = labelColor)
        // One line, made smaller in a narrow tile: a date or an amount broken in two reads as another number.
        Text(
            value, style = ShelfTapText.statValue, color = valueColor, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = ShelfTapText.statLabel.fontSize, maxFontSize = ShelfTapText.statValue.fontSize),
        )
    }
}

/** The filled button of the app: shrinks a little while pressed (plan section 6.5). */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Button(onClick, modifier.pressScale(source), enabled, interactionSource = source, contentPadding = contentPadding, content = content)
}

/** The outlined button of the app, same press feedback. */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    OutlinedButton(onClick, modifier.pressScale(source), enabled, interactionSource = source, content = content)
}

/**
 * A full-width pill button (52 dp tall unless [height] says otherwise) that shrinks a little while pressed. When it is off it is the board's
 * quiet one: a light grey pill (the ink at 12%) with the words still in a strong colour, so that they stay readable.
 */
@Composable
internal fun PillAction(label: String, onClick: () -> Unit, container: Color, ink: Color, enabled: Boolean = true, height: androidx.compose.ui.unit.Dp = GlassSize.pillAction, description: String? = null, icon: String? = null) {
    val source = remember { MutableInteractionSource() }
    val c = MaterialTheme.shelfTap
    Box(
        Modifier.fillMaxWidth().heightIn(min = height).pressScale(source).clip(CircleShape).background(if (enabled) container else c.ink.copy(alpha = OFF_FILL))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        // An icon, when there is one, sits before the label (the lock screen's fingerprint).
        Row(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) LucideIcon(icon, tint = if (enabled) ink else c.ink2, size = Spacing.l + Spacing.xs)
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (enabled) ink else c.ink2, textAlign = TextAlign.Center)
        }
    }
}

private const val OFF_FILL = 0.12f

/**
 * A text field with its label above it, as in the boards: 50 dp tall, a rounded box with an edge strong enough to be seen (3:1), the label
 * read out by TalkBack. With [password] the text is hidden and an eye at the end (a bookmark-like morph) shows or hides it; the
 * shown state is never saved.
 */
@Composable
fun LabeledField(
    label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text, password: Boolean = false, enabled: Boolean = true, placeholder: String? = null,
    autofill: androidx.compose.ui.autofill.ContentType? = null,
    /** Turns the keyboard's enter key into "done". */
    onDone: (() -> Unit)? = null,
) {
    val c = MaterialTheme.shelfTap
    var shown by remember { mutableStateOf(false) }
    val eyeDescription = stringResource(if (shown) R.string.password_hide else R.string.password_show)
    val shape = RoundedCornerShape(Spacing.l)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = c.ink2, modifier = Modifier.clearAndSetSemantics {})
        Box(Modifier.fillMaxWidth().heightIn(min = LoginSize.field).clip(shape).background(c.surface).border(BorderStroke(Radius.hairline, c.ink.copy(alpha = FIELD_EDGE)), shape)) {
            BasicTextField(
                value = value, onValueChange = onValueChange, enabled = enabled, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink), cursorBrush = SolidColor(c.ink),
                visualTransformation = if (password && !shown) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Unspecified),
                keyboardActions = KeyboardActions(onDone = onDone?.let { done -> { done() } }),
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = label
                    if (autofill != null) contentType = autofill // e.g. SmsOtpCode: the keyboard offers the code from the SMS or the mail
                },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().heightIn(min = LoginSize.field).padding(start = Spacing.l, end = if (password) Spacing.xl * 2 + Spacing.xs else Spacing.l), contentAlignment = Alignment.CenterStart) {
                        inner()
                        if (value.isEmpty() && placeholder != null) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = c.ink3, modifier = Modifier.clearAndSetSemantics {})
                    }
                },
            )
            if (password) {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = Spacing.xs).size(Spacing.touch - Spacing.xs)
                        .semantics { contentDescription = eyeDescription }.pressable(RoundedCornerShape(Spacing.m), { shown = !shown }, shrink = false),
                    contentAlignment = Alignment.Center,
                ) { MorphIcon(LucideMorphs.EyeToEyeOff, toEnd = shown, tint = c.ink2) }
            }
        }
    }
}

private const val FIELD_EDGE = 0.5f

/** A quiet text button with a 48 dp touch height. */
@Composable
internal fun TextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, ink: Color = MaterialTheme.shelfTap.ink) {
    Box(modifier.heightIn(min = Spacing.touch).pressable(CircleShape, onClick).padding(horizontal = Spacing.l), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = ink)
    }
}
