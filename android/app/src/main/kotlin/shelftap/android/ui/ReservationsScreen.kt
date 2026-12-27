package shelftap.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.Reservation
import shelftap.android.api.ReservationStatus
import shelftap.android.data.Repository
import shelftap.android.ui.theme.CoverSize
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.dangerSolid
import shelftap.android.ui.theme.itemMotion
import shelftap.android.ui.theme.pressScale
import shelftap.android.ui.theme.readyFill
import shelftap.android.ui.theme.rememberRiseIn
import shelftap.android.ui.theme.riseIn
import shelftap.android.ui.theme.shelfTap

/** READY first (the member at the desk needs its code), then WAITING, then the closed ones. Stable: the server's order holds within each. */
internal fun readyFirst(list: List<Reservation>): List<Reservation> = list.sortedBy {
    when (it.status) {
        ReservationStatus.READY -> 0
        ReservationStatus.WAITING -> 1
        else -> 2
    }
}

class ReservationsViewModel(
    private val repo: Repository,
    private val offlineCovers: suspend (Collection<String>) -> Map<String, String> = { emptyMap() },
) : ViewModel() {
    private val _state = MutableStateFlow(ListState<Reservation>())
    val state: StateFlow<ListState<Reservation>> = _state.asStateFlow()

    private val _covers = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Resolved cover URLs by titleId, reusing seen catalog titles, offline catalog, and bounded title lookups. */
    val covers: StateFlow<Map<String, String>> = _covers.asStateFlow()
    private val attemptedCoverIds = HashSet<String>()

    internal val fetches = Fetches(viewModelScope)
    /** True while a pull-to-refresh runs (the indicator). */
    val refreshing: StateFlow<Boolean> = fetches.pulling

    init {
        load()
    }

    fun load() {
        _state.value = ListState()
        fetches.restart {
            val list = try { Load.Ready(readyFirst(repo.reservations())) } catch (e: ApiException) { e.toFailed() }
            _state.update { it.copy(list = list) }
            if (list is Load.Ready) resolveCovers(list.value)
        }
    }

    /**
     * Asks again (a returned copy is now held for the member: WAITING became READY), by a pull ([pulled]) or quietly when the screen
     * comes back into view. The list stays while it asks; a failure keeps it and says why above it. Before the list has loaded it is
     * the plain load, and nothing runs twice.
     */
    fun refresh(pulled: Boolean = false) {
        if (_state.value.list !is Load.Ready) {
            if (!fetches.running) load()
            return
        }
        fetches.again(pulled) {
            try {
                val list = readyFirst(repo.reservations())
                _state.update { it.copy(list = Load.Ready(list), error = null, errorOffline = false) }
                resolveCovers(list)
            } catch (e: ApiException) {
                _state.update { it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network) }
            }
        }
    }

    private suspend fun resolveCovers(reservations: List<Reservation>) {
        val ids = reservations.map { it.titleId }.distinct()
        if (ids.isEmpty()) return
        val known = _covers.value.toMutableMap()
        val missing = ArrayList<String>()
        for (id in ids) {
            if (known.containsKey(id)) continue
            val seen = repo.seenTitle(id)?.coverUrl
            if (seen != null) known[id] = seen else missing += id
        }
        if (missing.isNotEmpty()) {
            val cached = runCatching { offlineCovers(missing) }.getOrDefault(emptyMap())
            known.putAll(cached)
        }
        _covers.value = known.toMap()

        // Fetch details for a bounded set of still-missing titles so covers show even on a cold start without visiting Catalog.
        val toFetch = missing.filter { !known.containsKey(it) && it !in attemptedCoverIds }.take(MAX_COVER_FETCHES)
        if (toFetch.isEmpty()) return
        toFetch.forEach { attemptedCoverIds += it }
        var changed = false
        for (id in toFetch) {
            val url = try { repo.title(id).coverUrl } catch (_: ApiException) { null }
            if (url != null) {
                known[id] = url
                changed = true
            }
        }
        if (changed) _covers.value = known.toMap()
    }

    /** Cancels after the member agreed in the card; the id goes to `confirmed` only once the server answered. */
    fun cancel(reservation: Reservation) {
        _state.update { it.copy(busyId = reservation.reservationId, error = null, errorOffline = false) }
        viewModelScope.launch {
            try {
                repo.cancelReservation(reservation.reservationId)
                _state.update { s ->
                    val list = (s.list as? Load.Ready)?.value?.map {
                        if (it.reservationId == reservation.reservationId) it.copy(status = ReservationStatus.CANCELLED) else it
                    }
                    s.copy(list = list?.let { Load.Ready(it) } ?: s.list, busyId = null, confirmed = s.confirmed + reservation.reservationId)
                }
            } catch (e: ApiException) {
                _state.update { it.copy(busyId = null, error = e.userMessage(), errorOffline = e is ApiException.Network) }
            }
        }
    }

    companion object {
        private const val MAX_COVER_FETCHES = 10
    }
}

private const val CARD_FILL = 0.8f
private const val CHIP_FILL_READY = 0.2f
private const val CHIP_EDGE_READY = 0.4f
private val CHIP_PAD_H = 10.dp
private val CHIP_PAD_V = 4.dp
private const val OUTLINE_ALPHA = 0.2f

/**
 * The member's reservations, built to the board `Reservations`: a book that is ready to collect gets a deep teal card, the others a
 * glass card with a "Waiting" chip; cancelling asks first inside the card ("Keep it" / "Cancel reservation") and, once the server
 * answered, the card gives way to a one-line notice. A ready card also shows the ticket code to give the librarian. Not shown,
 * because the API has no such data: the author, and a promise to notify.
 */
@Composable
fun ReservationsScreen(onCheckout: () -> Unit) {
    val vm = appViewModel { ReservationsViewModel(it.repository, offlineCovers = it.offlineCatalog::findCoverUrls) }
    val state by vm.state.collectAsStateWithLifecycle()
    val covers by vm.covers.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    RefreshBox(refreshing, onRefresh = { vm.refresh(pulled = true) }) {
        LoadView(state.list, onRetry = vm::load, loading = { SkeletonList(modifier = Modifier.fillMaxSize()) }) { reservations ->
            val rise = rememberRiseIn()
            val selected = reservations.firstOrNull { it.reservationId == selectedId && it.reservationId !in state.confirmed }
                ?: reservations.firstOrNull { it.reservationId !in state.confirmed }
            val card: @Composable (Reservation, Modifier) -> Unit = { r, mod ->
                ReservationCard(
                    r, coverUrl = covers[r.titleId],
                    asking = asking == r.reservationId, busy = state.busyId == r.reservationId, canTap = state.busyId == null,
                    onAsk = { asking = r.reservationId }, onKeep = { asking = null },
                    onCancel = { vm.cancel(r); asking = null }, onCheckout = onCheckout,
                    modifier = mod,
                )
            }
            val listContent: @Composable (Boolean) -> Unit = { twoPane ->
                LazyColumn(
                    Modifier.fillMaxSize(), state = rememberPreparedListState(), contentPadding = pagePadding(GlassSize.page, Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs),
                ) {
                    state.error?.let { err -> item { ErrorBanner(err, offline = state.errorOffline, onRetry = { vm.refresh(pulled = true) }) } }
                    if (reservations.isEmpty()) item { EmptyState(R.string.reservations_empty, R.string.reservations_empty_hint, Modifier.fillParentMaxSize()) }
                    itemsIndexed(reservations, key = { _, it -> it.reservationId }) { index, r ->
                        val mod = Modifier.then(itemMotion()).riseIn(index, rise)
                        when {
                            r.reservationId in state.confirmed -> CancelledNotice(r.title, mod)
                            // Beside a detail pane the list holds short rows; the card with its buttons is the pane.
                            twoPane -> ReservationRow(r, coverUrl = covers[r.titleId], selected = r.reservationId == selected?.reservationId, onClick = { selectedId = r.reservationId }, modifier = mod)
                            else -> card(r, mod)
                        }
                    }
                }
            }
            if (reservations.isEmpty()) {
                listContent(false)
            } else {
                TwoPane(
                    detailTitle = stringResource(R.string.res_detail_title), list = listContent,
                    detail = { selected?.let { card(it, Modifier) } },
                )
            }
        }
    }
}

/** One reservation as a short row of the list beside a detail pane: its cover, its title and where it stands. */
@Composable
private fun ReservationRow(r: Reservation, coverUrl: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    val ready = r.status == ReservationStatus.READY
    val shape = RoundedCornerShape(Radius.card)
    val status = stringResource(
        when (r.status) {
            ReservationStatus.READY -> R.string.res_chip_ready
            ReservationStatus.WAITING -> R.string.res_chip_waiting
            ReservationStatus.FULFILLED -> R.string.res_fulfilled
            ReservationStatus.CANCELLED -> R.string.res_cancelled
            ReservationStatus.EXPIRED -> R.string.res_expired
        },
    )
    Row(
        modifier.fillMaxWidth().pressable(shape, onClick, role = null, row = true).background(if (ready) readyFill else c.glass.copy(alpha = CARD_FILL))
            .then(if (selected) Modifier.border(BorderStroke(Radius.hairline * 2, if (ready) Color.White else c.ink3), shape) else Modifier)
            .padding(Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2), verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(coverUrl, r.title, Modifier.size(CoverSize.rowWidth, CoverSize.rowHeight), RoundedCornerShape(Spacing.s))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, color = if (ready) Color.White else c.ink, maxLines = 2)
            Text(status, style = MaterialTheme.typography.bodyMedium, color = if (ready) Color.White.copy(alpha = 0.9f) else c.ink2)
        }
    }
}

@Composable
private fun CancelledNotice(title: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    Text(
        stringResource(R.string.reservations_cancelled_notice, title), style = MaterialTheme.typography.bodyMedium, color = c.ink2,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.stat)).background(c.surface).padding(horizontal = Spacing.l, vertical = Spacing.m + Spacing.xs / 2)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ReservationCard(
    r: Reservation, coverUrl: String?, asking: Boolean, busy: Boolean, canTap: Boolean, onAsk: () -> Unit, onKeep: () -> Unit, onCancel: () -> Unit,
    onCheckout: () -> Unit, modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.shelfTap
    val ready = r.status == ReservationStatus.READY
    val ink = if (ready) Color.White else c.ink
    val sub = if (ready) Color.White.copy(alpha = 0.9f) else c.ink2
    val open = r.status == ReservationStatus.WAITING || r.status == ReservationStatus.READY
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.banner)).background(if (ready) readyFill else c.glass.copy(alpha = CARD_FILL)).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2)) {
            Cover(coverUrl, r.title, Modifier.size(GlassSize.loanCoverWidth, GlassSize.loanCoverHeight), RoundedCornerShape(Spacing.m))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
                StatusChip(
                    stringResource(
                        when (r.status) {
                            ReservationStatus.READY -> R.string.res_chip_ready
                            ReservationStatus.WAITING -> R.string.res_chip_waiting
                            ReservationStatus.FULFILLED -> R.string.res_fulfilled
                            ReservationStatus.CANCELLED -> R.string.res_cancelled
                            ReservationStatus.EXPIRED -> R.string.res_expired
                        },
                    ),
                    ready,
                )
                Text(r.title, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 3)
                val line = when (r.status) {
                    ReservationStatus.WAITING -> stringResource(R.string.res_waiting, formatDay(r.placedAt))
                    ReservationStatus.READY -> when {
                        r.holdUntil != null && r.fromShelf -> stringResource(R.string.res_shelf_hold_until, formatDayTime(r.holdUntil))
                        r.holdUntil != null -> stringResource(R.string.res_ready_until, formatDayTime(r.holdUntil))
                        else -> r.readyAt?.let { stringResource(R.string.res_ready_since, formatDay(it)) } ?: stringResource(R.string.res_ready)
                    }
                    else -> null
                }
                if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = sub)
                if (r.status == ReservationStatus.WAITING) r.ticketCode?.let {
                    Text(stringResource(R.string.ticket_code, it), style = MaterialTheme.typography.bodySmall, color = sub)
                }
            }
        }
        // Ready: the code the librarian asks for, large, with the hold end in the line above.
        if (ready && r.ticketCode != null) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(r.ticketCode, style = MaterialTheme.typography.headlineLarge, color = ink, textAlign = TextAlign.Center)
                Text(stringResource(R.string.res_give_code), style = MaterialTheme.typography.bodyMedium, color = sub, textAlign = TextAlign.Center)
            }
        }
        if (ready) {
            // Where the held copy is, and the way to take it without waiting at the desk.
            pickupPlace(r)?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = ink) }
            r.barcode?.let { Text(stringResource(R.string.res_copy_barcode, it), style = MaterialTheme.typography.bodyMedium, color = sub) }
            val borrowFor = stringResource(R.string.res_tap_to_borrow_for, r.title) // two ready books, two buttons told apart
            OutlinePill(
                stringResource(R.string.res_tap_to_borrow), onCheckout, Modifier.fillMaxWidth().semantics { contentDescription = borrowFor },
                ink = readyFill, edge = Color.White, container = Color.White,
            )
        }
        if (open) {
            val cancelFor = stringResource(R.string.reservations_cancel_for, r.title)
            if (asking) {
                // Asked inside the card, not in a dialog: "Keep it" is the first and the calmer choice.
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.tile + Spacing.xs)).background(MaterialTheme.colorScheme.background).padding(Spacing.m + Spacing.xs / 2),
                    verticalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2),
                ) {
                    Text(stringResource(R.string.reservations_cancel_ask, r.title), style = MaterialTheme.typography.titleSmall, color = c.ink)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        OutlinePill(stringResource(R.string.reservations_keep), onKeep, Modifier.weight(1f), container = c.surface, ink = c.ink)
                        SolidPill(stringResource(R.string.reservations_cancel), onCancel, Modifier.weight(1f).semantics { contentDescription = cancelFor }, enabled = canTap)
                    }
                }
            } else {
                OutlinePill(
                    stringResource(if (busy) R.string.busy_dots else R.string.reservations_cancel), onAsk,
                    Modifier.semantics { contentDescription = cancelFor }, enabled = canTap, ink = ink, edge = ink.copy(alpha = OUTLINE_ALPHA),
                )
            }
        }
    }
}

/** Null when the server does not say which copy is held. */
@Composable
private fun pickupPlace(r: Reservation): String? = when {
    r.onHoldsShelf -> stringResource(R.string.res_on_holds_shelf)
    r.barcode == null -> null
    r.shelf != null -> stringResource(R.string.res_fetching_or_shelf, r.shelf)
    else -> stringResource(R.string.res_fetching)
}

@Composable
private fun StatusChip(label: String, onTeal: Boolean) {
    val c = MaterialTheme.shelfTap
    val shape = CircleShape
    Text(
        label, style = MaterialTheme.typography.labelMedium, color = if (onTeal) Color.White else c.ink2,
        modifier = Modifier.clip(shape)
            .then(
                if (onTeal) Modifier.background(Color.White.copy(alpha = CHIP_FILL_READY)).border(BorderStroke(Radius.hairline, Color.White.copy(alpha = CHIP_EDGE_READY)), shape)
                else Modifier.background(MaterialTheme.colorScheme.background),
            )
            .padding(horizontal = CHIP_PAD_H, vertical = CHIP_PAD_V),
    )
}

/** A pill with an outline (44 dp tall), as the board's "Hủy đặt trước" and "Giữ lại". */
@Composable
internal fun OutlinePill(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    ink: Color = MaterialTheme.shelfTap.ink, edge: Color = MaterialTheme.shelfTap.ink.copy(alpha = OUTLINE_ALPHA), container: Color = Color.Transparent,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = GlassSize.renewButton).pressScale(source).clip(CircleShape).background(container)
            .border(BorderStroke(Radius.hairline, edge), CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) { Text(label, style = MaterialTheme.typography.titleSmall, color = ink, textAlign = TextAlign.Center) }
}

/** A solid red pill (44 dp tall) for the step that cannot be taken back. */
@Composable
private fun SolidPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = GlassSize.renewButton).pressScale(source).clip(CircleShape).background(dangerSolid)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) { Text(label, style = MaterialTheme.typography.titleSmall, color = Color.White, textAlign = TextAlign.Center) }
}
