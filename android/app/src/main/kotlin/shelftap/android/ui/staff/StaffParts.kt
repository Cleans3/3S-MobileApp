package shelftap.android.ui.staff

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.Belongs
import shelftap.android.api.CopyStatus
import shelftap.android.api.DeskCopy
import shelftap.android.nfc.NfcAvailability
import shelftap.android.nfc.TagReader
import shelftap.android.ui.BarcodeScannerDialog
import shelftap.android.ui.Cover
import shelftap.android.ui.LabeledField
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.LocalContainer
import shelftap.android.ui.NfcReaderEffect
import shelftap.android.ui.OutlinePill
import shelftap.android.ui.SecondaryButton
import shelftap.android.ui.formatDay
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.CoverSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.dangerSolid
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.shelfTap

private const val MAX_CODE = 64

/**
 * The ways to name a book, on every scan screen: the NFC reader, on while the screen is, and the camera or the keyboard for a printed code.
 * A screen with a lazy list calls [rememberBookReader] itself and puts only [ScanControls] in the list: a list item that is
 * scrolled away is disposed, and the reader must not go off with it.
 */
@Composable
internal fun ScanInput(@StringRes hint: Int, onCode: (BookCode) -> Unit, onNotBook: () -> Unit, modifier: Modifier = Modifier) =
    ScanControls(hint, rememberBookReader(onCode, onNotBook), onCode, modifier)

/**
 * The NFC reader, on while the caller is composed and resumed; the answer is whether there is one to use.
 * A tap counts as use of the app (the idle limit), since a librarian can tag for minutes without touching the screen.
 */
@Composable
internal fun rememberBookReader(onCode: (BookCode) -> Unit, onNotBook: () -> Unit): NfcAvailability {
    val container = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gate = remember { TapGate(SystemClock::elapsedRealtime) }
    var nfc by remember { mutableStateOf(TagReader.availability(context)) }
    LifecycleResumeEffect(Unit) {
        nfc = TagReader.availability(context)
        onPauseOrDispose { }
    }
    if (nfc == NfcAvailability.READY) {
        NfcReaderEffect(TagReader.BOOK_FLAGS) { tag ->
            val seen = tag.id.contentToString()
            val id = TagReader.bookTagId(tag) // null for a member card
            scope.launch { // the callback is on the reader's thread
                if (!gate.accept(seen)) return@launch
                container.inactivity.touch()
                if (id == null) onNotBook() else onCode(BookCode(id, isTag = true))
            }
        }
    }
    return nfc
}

@Composable
internal fun ScanControls(@StringRes hint: Int, nfc: NfcAvailability, onCode: (BookCode) -> Unit, modifier: Modifier = Modifier) {
    val container = LocalContainer.current
    val context = LocalContext.current
    var camera by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    // A code read from print, by the camera or by eye: a worn barcode or a phone without NFC must not stop the desk.
    fun printed(code: String) {
        container.inactivity.touch()
        onCode(BookCode(code.trim(), isTag = false))
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(hint), style = MaterialTheme.typography.bodyLarge)
        if (nfc != NfcAvailability.READY) {
            Text(
                stringResource(if (nfc == NfcAvailability.MISSING) R.string.nfc_missing else R.string.nfc_off),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.danger,
            )
            if (nfc == NfcAvailability.DISABLED) {
                SecondaryButton(onClick = { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) { Text(stringResource(R.string.nfc_open_settings)) }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            SecondaryButton(onClick = { camera = true }, modifier = Modifier.weight(1f)) {
                LucideIcon(LucideIcons.ScanBarcode, tint = MaterialTheme.shelfTap.primary, size = Spacing.l + Spacing.xs)
                Text(stringResource(R.string.staff_scan_camera), modifier = Modifier.padding(start = Spacing.s))
            }
            SecondaryButton(onClick = { typing = !typing }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.staff_type_code)) }
        }
        if (typing) {
            val focus = remember { FocusRequester() }
            val submit = {
                if (typed.isNotBlank()) {
                    val code = typed
                    typed = ""
                    typing = false
                    printed(code)
                }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
            LabeledField(
                stringResource(R.string.staff_code_field), typed, { typed = it.take(MAX_CODE) }, Modifier.focusRequester(focus),
                keyboardType = KeyboardType.Ascii, onDone = submit,
            )
            PrimaryButton(onClick = submit, enabled = typed.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.staff_code_confirm))
            }
        }
    }
    if (camera) {
        BarcodeScannerDialog(
            onDismiss = { camera = false }, onOpenTitle = {}, hint = R.string.staff_scanner_hint,
            onCode = { code ->
                camera = false
                printed(code)
            },
        )
    }
}

/** A book on a card: its cover, title and facts, with what can be done under them at full width. */
@Composable
internal fun BookCard(
    title: String, coverUrl: String?, modifier: Modifier = Modifier, lines: @Composable ColumnScope.() -> Unit = {},
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(MaterialTheme.shelfTap.surface).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Cover(coverUrl, title, Modifier.size(CoverSize.rowWidth, CoverSize.rowHeight), RoundedCornerShape(Spacing.s))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                lines()
            }
        }
        actions()
    }
}

enum class Tone { OK, BAD, PLAIN }

/** What just happened, announced when it appears. The icon and the words carry it; the colour only repeats them. */
@Composable
internal fun Notice(text: String, tone: Tone, modifier: Modifier = Modifier, actions: @Composable ColumnScope.() -> Unit = {}) {
    val c = MaterialTheme.shelfTap
    val fill = when (tone) {
        Tone.OK -> okFill
        Tone.BAD -> dangerSolid
        Tone.PLAIN -> c.surface
    }
    val ink = if (tone == Tone.PLAIN) c.ink else Color.White
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(fill).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            LucideIcon(if (tone == Tone.OK) LucideIcons.Check else LucideIcons.CircleAlert, tint = ink, size = Spacing.xl)
            Text(text, style = MaterialTheme.typography.titleSmall, color = ink, modifier = Modifier.weight(1f))
        }
        actions()
    }
}

/** A button on a coloured [Notice]: solid white, so that it reads as a button on red in both themes. */
@Composable
internal fun NoticeButton(text: String, onClick: () -> Unit, enabled: Boolean = true) =
    OutlinePill(text, onClick, Modifier.fillMaxWidth(), enabled, ink = dangerSolid, edge = Color.White, container = Color.White)

/** A line of facts under a title. */
@Composable
internal fun Fact(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.ink2)

/** Where the copy should be. */
@Composable
internal fun placeText(copy: DeskCopy): String = when (copy.belongs) {
    Belongs.READER -> copy.dueAt?.let { stringResource(R.string.staff_place_reader_due, formatDay(it)) } ?: stringResource(R.string.staff_place_reader)
    Belongs.HOLDS_SHELF -> stringResource(R.string.staff_place_holds)
    Belongs.OPEN_SHELF -> copy.shelf?.let { stringResource(R.string.staff_place_shelf, it) } ?: stringResource(R.string.staff_place_open)
    Belongs.OFF_SHELF -> stringResource(if (copy.status == CopyStatus.LOST) R.string.staff_place_lost else R.string.staff_place_withdrawn)
}
