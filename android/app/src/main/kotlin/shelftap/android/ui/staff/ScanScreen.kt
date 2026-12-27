package shelftap.android.ui.staff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.api.DeskLookup
import shelftap.android.ui.ErrorBanner
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.appViewModel
import shelftap.android.ui.formatVnd
import shelftap.android.ui.theme.Spacing

/** Quét: tap or scan any book. [onTag] opens the tagging screen for a code (or with none). */
@Composable
fun ScanScreen(onTag: (String?) -> Unit) {
    val vm = appViewModel { ScanViewModel(it.staff) }
    val state by vm.state.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        ScanInput(R.string.staff_scan_hint, onCode = vm::scanned, onNotBook = vm::notABook)
        state.error?.let { ErrorBanner(it) }
        state.returned?.let { result ->
            val fine = result.fine?.let { stringResource(R.string.staff_fine, formatVnd(it.amountVnd)) }
            Notice(listOfNotNull(stringResource(R.string.staff_returned), fine).joinToString(" · "), Tone.OK)
        }
        if (state.unknown) {
            Notice(stringResource(R.string.staff_unknown_code, state.code?.value.orEmpty()), Tone.BAD)
            PrimaryButton(onClick = { onTag(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.staff_action_tag)) }
        }
        state.found?.let { found -> ScannedBook(found, busy = state.busy, onAct = vm::act, onTag = onTag) }
        if (state.busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun ScannedBook(found: DeskLookup, busy: Boolean, onAct: (ScanAction) -> Unit, onTag: (String?) -> Unit) {
    val copy = found.copy
    BookCard(
        found.title, found.coverUrl,
        lines = {
            Fact(found.authors.joinToString(", "))
            if (copy == null) {
                Fact(stringResource(R.string.staff_isbn, found.isbn))
                return@BookCard
            }
            Fact(stringResource(R.string.staff_barcode, copy.barcode))
            Fact(placeText(copy))
            copy.hold?.ticketCode?.let { Fact(stringResource(R.string.ticket_code, it)) }
            if (copy.hold != null) Fact(stringResource(if (copy.onHoldsShelf) R.string.staff_state_waiting else R.string.staff_state_to_fetch))
            else if (copy.onHoldsShelf) Fact(stringResource(R.string.staff_state_to_clear))
            if (copy.tagId == null) Fact(stringResource(R.string.staff_state_untagged))
        },
    ) {
        val action = nextAction(found) ?: return@BookCard
        PrimaryButton(
            enabled = !busy, modifier = Modifier.fillMaxWidth(),
            onClick = {
                when (action) {
                    ScanAction.TAG -> onTag(copy?.barcode)
                    ScanAction.ADD_COPY -> onTag(found.isbn)
                    else -> onAct(action)
                }
            },
        ) {
            Text(
                stringResource(
                    when (action) {
                        ScanAction.TAKE_RETURN -> R.string.staff_action_return
                        ScanAction.TO_HOLDS_SHELF -> R.string.staff_action_to_holds
                        ScanAction.TO_OPEN_SHELF -> R.string.staff_action_to_shelf
                        ScanAction.TAG -> R.string.staff_action_tag
                        ScanAction.ADD_COPY -> R.string.staff_action_add_copy
                    },
                ),
            )
        }
    }
}
