package shelftap.android.ui.staff

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.ui.LoadView
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.RefreshBox
import shelftap.android.ui.appViewModel
import shelftap.android.ui.formatDayTime
import shelftap.android.ui.theme.Spacing

/** Kệ đặt trước: the three rounds. No reader's name is shown, the ticket code is. */
@Composable
fun HoldsScreen() {
    val vm = appViewModel { HoldsViewModel(it.staff) }
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    val nfc = rememberBookReader(vm::scanned, vm::notABook)
    Column(Modifier.fillMaxSize()) {
        // What the last tap did stays put; the rest, the scan buttons too, scrolls (at a large font they fill half the screen).
        state.message?.let {
            Notice(it.asString(), if (state.failed) Tone.BAD else Tone.OK, Modifier.padding(horizontal = Spacing.l))
        }
        RefreshBox(refreshing, onRefresh = { vm.refresh(pulled = true) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            LoadView(state.lists, onRetry = vm::load) { lists ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    item(key = "input") { ScanControls(R.string.staff_holds_hint, nfc, onCode = vm::scanned) }
                    section(R.string.staff_holds_fetch, lists.fetch.size)
                    items(lists.fetch, key = { "fetch-" + it.reservationId }) { row ->
                        BookCard(
                            row.title, row.coverUrl,
                            lines = {
                                Fact(stringResource(R.string.staff_barcode, row.barcode))
                                Text(
                                    row.shelf?.let { stringResource(R.string.staff_place_shelf, it) } ?: stringResource(R.string.staff_place_open),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                row.ticketCode?.let { Fact(stringResource(R.string.ticket_code, it)) }
                                row.holdUntil?.let { Fact(stringResource(R.string.staff_hold_until, formatDayTime(it))) }
                            },
                        ) {
                            PrimaryButton(onClick = { vm.stage(row.barcode) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.staff_action_to_holds))
                            }
                        }
                    }
                    section(R.string.staff_holds_ready, lists.waiting.size)
                    items(lists.waiting, key = { "waiting-" + it.reservationId }) { row ->
                        BookCard(
                            row.title, row.coverUrl,
                            lines = {
                                Fact(stringResource(R.string.staff_barcode, row.barcode))
                                row.ticketCode?.let { Text(stringResource(R.string.ticket_code, it), style = MaterialTheme.typography.titleSmall) }
                                row.holdUntil?.let { Fact(stringResource(R.string.staff_hold_until, formatDayTime(it))) }
                            },
                        )
                    }
                    section(R.string.staff_holds_clear, lists.clear.size)
                    items(lists.clear, key = { "clear-" + it.copyId }) { row ->
                        BookCard(
                            row.title, row.coverUrl,
                            lines = {
                                Fact(stringResource(R.string.staff_barcode, row.barcode))
                                Text(
                                    row.shelf?.let { stringResource(R.string.staff_place_shelf, it) } ?: stringResource(R.string.staff_place_open),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            },
                        ) {
                            PrimaryButton(onClick = { vm.putBack(row.barcode) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.staff_action_to_shelf))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.section(@StringRes title: Int, count: Int) = item(key = title) {
    Text(
        stringResource(title, count), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = Spacing.s).semantics { heading() },
    )
}
