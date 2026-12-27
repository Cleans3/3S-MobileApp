package shelftap.android.ui.staff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.appViewModel
import shelftap.android.ui.formatVnd
import shelftap.android.ui.theme.Spacing

/** Nhận trả: tap after tap, each result says where the book goes. */
@Composable
fun ReturnScreen() {
    val vm = appViewModel { ReturnViewModel(it.staff) }
    val state by vm.state.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val answered = state.items.count { it.status != ReturnStatus.SENDING }
    var buzzed by remember { mutableIntStateOf(answered) }
    LaunchedEffect(answered) {
        if (answered > buzzed) {
            val bad = state.items.firstOrNull { it.status != ReturnStatus.SENDING }?.status.let { it == ReturnStatus.FAILED || it == ReturnStatus.UNKNOWN }
            haptics.performHapticFeedback(if (bad) HapticFeedbackType.Reject else HapticFeedbackType.Confirm)
        }
        buzzed = answered
    }
    val nfc = rememberBookReader(vm::scanned, vm::notABook)
    val list = rememberLazyListState()
    LaunchedEffect(state.items.firstOrNull()?.id) { list.animateScrollToItem(0) } // the newest tap's answer is at the top
    LazyColumn(Modifier.fillMaxSize().imePadding(), list, contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        item(key = "input") { ScanControls(R.string.staff_return_hint, nfc, onCode = vm::scanned) }
        if (state.notABook) item(key = "not-a-book") { Notice(stringResource(R.string.err_not_book_tag), Tone.BAD) }
        items(state.items, key = { it.id }) { ReturnRow(it, onShelve = { vm.shelve(it.id) }, onRetry = { vm.retry(it.id) }) }
    }
}

@Composable
private fun ReturnRow(item: ReturnItem, onShelve: () -> Unit, onRetry: () -> Unit) {
    when (item.status) {
        ReturnStatus.SENDING -> BookCard(item.code.value, null) { CircularProgressIndicator() }
        ReturnStatus.UNKNOWN -> Notice(stringResource(R.string.staff_unknown_code, item.code.value), Tone.BAD)
        ReturnStatus.FAILED -> Notice(listOfNotNull(item.code.value, item.error?.asString()).joinToString(" · "), Tone.BAD) {
            NoticeButton(stringResource(R.string.action_retry), onRetry)
        }
        ReturnStatus.RETURNED, ReturnStatus.NOT_ON_LOAN -> {
            val copy = item.found?.copy
            val title = item.result?.loan?.title ?: item.found?.title ?: item.code.value
            BookCard(
                title, item.found?.coverUrl,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                lines = {
                    (item.result?.loan?.barcode ?: copy?.barcode)?.let { Fact(stringResource(R.string.staff_barcode, it)) }
                    Fact(stringResource(if (item.status == ReturnStatus.RETURNED) R.string.staff_returned else R.string.staff_not_on_loan))
                    item.result?.fine?.let {
                        Text(stringResource(R.string.staff_fine, formatVnd(it.amountVnd)), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    }
                    val place = when {
                        item.forHoldsShelf -> stringResource(R.string.staff_place_holds)
                        copy != null -> placeText(copy)
                        else -> stringResource(R.string.staff_place_unknown)
                    }
                    Text(place, style = MaterialTheme.typography.headlineSmall)
                },
            ) {
                item.error?.let { Text(it.asString(), color = MaterialTheme.colorScheme.error) }
                if (item.forHoldsShelf && item.shelved) Fact(stringResource(R.string.staff_shelved))
                else if (item.forHoldsShelf) {
                    PrimaryButton(onClick = onShelve, enabled = !item.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.staff_action_to_holds)) }
                }
            }
        }
    }
}
