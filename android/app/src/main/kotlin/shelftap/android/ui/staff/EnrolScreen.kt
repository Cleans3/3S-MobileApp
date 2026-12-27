package shelftap.android.ui.staff

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.ui.LabeledField
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.SecondaryButton
import shelftap.android.ui.appViewModel
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

/** Thêm sách, gắn thẻ. [openCode] is a book another screen sent here; [onOpened] takes it back once used. */
@Composable
fun EnrolScreen(openCode: String? = null, onOpened: () -> Unit = {}) {
    val vm = appViewModel { EnrolViewModel(it.staff) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(openCode) {
        if (openCode != null) {
            vm.open(openCode)
            onOpened()
        }
    }
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState() // what a tap did shows at the top, so the page goes there
    var buzzed by remember { mutableIntStateOf(state.savedCount) }
    LaunchedEffect(state.savedCount) {
        val saved = state.savedCount > buzzed
        buzzed = state.savedCount
        if (saved) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            scroll.animateScrollTo(0)
        }
    }
    LaunchedEffect(state.problem) {
        if (state.problem != null) {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            scroll.animateScrollTo(0)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).imePadding().padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        val title = state.title
        ScanInput(if (title == null) R.string.staff_enrol_scan_book else R.string.staff_enrol_tap, onCode = vm::scanned, onNotBook = vm::notABook)
        if (state.busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text(stringResource(R.string.staff_enrol_saving))
            }
        }
        // While a save is unconfirmed, the notice below says what went wrong and what to do; one red box is enough.
        state.problem?.takeUnless { it is EnrolProblem.Failed && state.unconfirmed != null }?.let {
            EnrolProblemNotice(it, busy = state.busy, onReplace = vm::replaceTag)
        }
        state.unconfirmed?.let {
            Notice(stringResource(R.string.staff_enrol_unconfirmed), Tone.BAD) {
                NoticeButton(stringResource(R.string.staff_enrol_skip), vm::skipUnconfirmed, enabled = !state.busy)
            }
        }
        // Only the last tap's news: after a refused or unanswered one, an older "saved" would read as this one's.
        state.saved?.takeIf { state.problem == null && state.unconfirmed == null }?.let { saved ->
            val shelf = saved.shelf?.let { stringResource(R.string.staff_place_shelf, it) }
            Notice(listOfNotNull(stringResource(R.string.staff_enrol_saved, saved.barcode), shelf).joinToString(" · "), Tone.OK)
        }
        if (state.newIsbn != null) NewTitleForm(state.newIsbn.orEmpty(), busy = state.busy, onSave = vm::createTitle, onCancel = vm::otherBook)
        if (title != null) {
            val target = state.target
            Text(
                when (target) {
                    null -> stringResource(R.string.staff_enrol_next_scan)
                    EnrolTarget.NewCopy -> stringResource(R.string.staff_enrol_next_new)
                    is EnrolTarget.Existing -> stringResource(R.string.staff_enrol_next_copy, target.copy.barcode)
                },
                style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            BookCard(
                title.title, title.coverUrl,
                lines = {
                    Fact(title.authors.joinToString(", "))
                    Fact(stringResource(R.string.staff_isbn, title.isbn))
                    Fact(stringResource(R.string.staff_enrol_copies, state.copies.size, state.copies.count { it.tagId != null }))
                },
            )
            val scanned = (target as? EnrolTarget.Existing)?.copy?.takeIf { !it.needsTag() }
            val choices = listOfNotNull(scanned) + state.copies.filter { it.needsTag() }
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.staff_enrol_new_copy), selected = target == EnrolTarget.NewCopy) { vm.choose(EnrolTarget.NewCopy) }
                choices.forEach { copy ->
                    val label = listOfNotNull(copy.barcode, copy.shelf?.let { stringResource(R.string.staff_place_shelf, it) }).joinToString(" · ")
                    Choice(label, selected = (target as? EnrolTarget.Existing)?.copy?.copyId == copy.copyId) { vm.choose(EnrolTarget.Existing(copy)) }
                }
            }
            LabeledField(stringResource(R.string.staff_enrol_shelf), state.shelf, vm::setShelf)
            SecondaryButton(onClick = vm::otherBook, enabled = !state.busy && state.unconfirmed == null, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.staff_enrol_other_book))
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.touch).clip(RoundedCornerShape(Radius.tile))
            .background(if (selected) MaterialTheme.shelfTap.surface else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EnrolProblemNotice(problem: EnrolProblem, busy: Boolean, onReplace: () -> Unit) {
    when (problem) {
        EnrolProblem.ScanBookFirst -> Notice(stringResource(R.string.staff_enrol_blank_sticker), Tone.PLAIN)
        EnrolProblem.ChooseCopy -> Notice(stringResource(R.string.staff_enrol_choose), Tone.BAD)
        EnrolProblem.ConfirmFirst -> Notice(stringResource(R.string.staff_enrol_confirm_first), Tone.BAD)
        is EnrolProblem.TagInUse -> {
            Notice(stringResource(R.string.staff_enrol_tag_in_use), Tone.BAD)
            val at = problem.at
            BookCard(at.title, at.coverUrl, lines = { at.copy?.let { Fact(stringResource(R.string.staff_barcode, it.barcode)) } })
        }
        is EnrolProblem.CopyHasTag -> Notice(stringResource(R.string.staff_enrol_has_tag, problem.copy.barcode), Tone.BAD) {
            NoticeButton(stringResource(R.string.staff_enrol_replace), onReplace, enabled = !busy)
        }
        is EnrolProblem.CopyOnLoan -> Notice(stringResource(R.string.staff_enrol_on_loan, problem.barcode), Tone.BAD)
        is EnrolProblem.UnknownCode -> Notice(stringResource(R.string.staff_unknown_code, problem.code), Tone.BAD)
        is EnrolProblem.Failed -> Notice(problem.message.asString(), Tone.BAD)
    }
}

@Composable
private fun NewTitleForm(isbn: String, busy: Boolean, onSave: (String, String, String) -> Unit, onCancel: () -> Unit) {
    var title by rememberSaveable(isbn) { mutableStateOf("") }
    var authors by rememberSaveable(isbn) { mutableStateOf("") }
    var subjects by rememberSaveable(isbn) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.staff_enrol_new_title, isbn), style = MaterialTheme.typography.titleLarge)
        LabeledField(stringResource(R.string.staff_enrol_title), title, { title = it.take(300) })
        LabeledField(stringResource(R.string.staff_enrol_authors), authors, { authors = it })
        LabeledField(stringResource(R.string.staff_enrol_subjects), subjects, { subjects = it })
        PrimaryButton(onClick = { onSave(title, authors, subjects) }, enabled = !busy && title.isNotBlank() && authors.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.staff_enrol_save_title))
        }
        SecondaryButton(onClick = onCancel, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
    }
}
