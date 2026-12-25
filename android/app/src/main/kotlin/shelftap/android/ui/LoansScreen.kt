package shelftap.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.api.Fine
import shelftap.android.api.FineKind
import shelftap.android.api.ReportKind
import shelftap.android.api.ReportSource
import shelftap.android.api.Loan
import shelftap.android.api.Wallet
import shelftap.android.data.Repository
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.icons.LucideMorphs
import shelftap.android.ui.icons.MorphIcon
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.busyFill
import shelftap.android.ui.theme.itemMotion
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.overdueEdge
import shelftap.android.ui.theme.pressScale
import shelftap.android.ui.theme.rememberRiseIn
import shelftap.android.ui.theme.riseIn
import shelftap.android.ui.theme.shelfTap

/** Whole calendar days from today to the due date: 0 today, negative once past. Null when the date cannot be read. */
internal fun daysToDue(dueAt: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Int? =
    try {
        ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), Instant.parse(dueAt).atZone(zone).toLocalDate()).toInt()
    } catch (_: DateTimeParseException) {
        null
    }

/** True when the due date (ISO instant from the server) is in the past. An unreadable date is not overdue. */
internal fun isOverdue(dueAt: String, now: Instant = Instant.now()): Boolean =
    try { Instant.parse(dueAt).isBefore(now) } catch (_: DateTimeParseException) { false }

/** What the member still owes for one loan: the sum of its unpaid fines. */
internal fun unpaidFor(fines: List<Fine>, loanId: String): Long = fines.filter { it.loanId == loanId && it.paidAt == null }.sumOf { it.amountVnd }

/** An amount of đồng with the locale's grouping ("2.000 ₫" in Vietnamese). */
internal fun formatVnd(amount: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(amount) + " ₫"

private val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

internal fun formatDay(iso: String): String =
    try { Instant.parse(iso).atZone(ZoneId.systemDefault()).format(DAY_MONTH_YEAR) } catch (_: DateTimeParseException) { iso }

/** The card is the glass of the mockup (0.8 over the page). */
private const val LOAN_FILL = 0.8f
private val OVERDUE_BORDER = 2.dp

data class PendingFinePay(val fine: Fine, val title: String?, val balanceVnd: Long)

class LoansViewModel(private val repo: Repository) : ViewModel() {
    private val _state = MutableStateFlow(ListState<Loan>())
    val state: StateFlow<ListState<Loan>> = _state.asStateFlow()

    /** The member's fines, or null while they load or when they could not be read (the loans do not wait for them). */
    private val _fines = MutableStateFlow<List<Fine>?>(null)
    val fines: StateFlow<List<Fine>?> = _fines.asStateFlow()

    private val _finesError = MutableStateFlow<Pair<UiText, Boolean>?>(null)
    /** Non-null when loading fines failed (shown as a retryable banner without hiding loans). */
    val finesError: StateFlow<Pair<UiText, Boolean>?> = _finesError.asStateFlow()

    private val _wallet = MutableStateFlow<Wallet?>(null)
    val wallet: StateFlow<Wallet?> = _wallet.asStateFlow()

    private val _pendingFine = MutableStateFlow<PendingFinePay?>(null)
    val pendingFine: StateFlow<PendingFinePay?> = _pendingFine.asStateFlow()

    private val _payingFineId = MutableStateFlow<String?>(null)
    val payingFineId: StateFlow<String?> = _payingFineId.asStateFlow()

    private val _paidAmount = MutableStateFlow<Long?>(null)
    val paidAmount: StateFlow<Long?> = _paidAmount.asStateFlow()

    /** A card session may not spend (403 STEP_UP_REQUIRED): true while the password dialog is open for the payment in [stepUpFine]. */
    private val _needsPassword = MutableStateFlow(false)
    val needsPassword: StateFlow<Boolean> = _needsPassword.asStateFlow()
    private var stepUpFine: PendingFinePay? = null

    internal val fetches = Fetches(viewModelScope)
    /** True while a pull-to-refresh runs (the indicator). */
    val refreshing: StateFlow<Boolean> = fetches.pulling

    init {
        load()
    }

    fun load() {
        _state.value = ListState()
        _fines.value = null
        _finesError.value = null
        _wallet.value = null
        _pendingFine.value = null
        _paidAmount.value = null
        fetches.restart {
            launch {
                val list = try { Load.Ready(repo.loans()) } catch (e: ApiException) { e.toFailed() }
                _state.update { it.copy(list = list) }
            }
            launch {
                try {
                    _fines.value = repo.fines()
                    _finesError.value = null
                } catch (e: ApiException) {
                    _fines.value = null
                    _finesError.value = e.userMessage() to (e is ApiException.Network)
                }
            }
            launch {
                _wallet.value = try { repo.wallet() } catch (e: ApiException) {
                    _state.update { if (it.error == null) it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network) else it }
                    null
                }
            }
        }
    }

    /**
     * Asks again for loans, fines and balance (a loan or a return at the desk, a fine paid there): by a pull ([pulled]) or quietly when
     * the screen comes back into view. The list stays on screen while it asks; a failure keeps it and says why above it. Before the
     * list has loaded it is the plain load (its skeleton or its retry), and nothing runs twice.
     */
    fun refresh(pulled: Boolean = false) {
        if (_state.value.list !is Load.Ready) {
            if (!fetches.running) load()
            return
        }
        fetches.again(pulled) {
            launch {
                try {
                    val loans = repo.loans()
                    _state.update { it.copy(list = Load.Ready(loans), error = null, errorOffline = false) }
                } catch (e: ApiException) {
                    _state.update { it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network) }
                }
            }
            launch {
                try {
                    _fines.value = repo.fines()
                    _finesError.value = null
                } catch (e: ApiException) {
                    _finesError.value = e.userMessage() to (e is ApiException.Network)
                }
            }
            launch {
                try {
                    _wallet.value = repo.wallet()
                } catch (e: ApiException) {
                    _state.update { if (it.error == null) it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network) else it }
                }
            }
        }
    }

    fun renew(loan: Loan) {
        _state.update { it.copy(busyId = loan.loanId, error = null, errorOffline = false) }
        viewModelScope.launch {
            try {
                val renewed = repo.renew(loan.loanId)
                _state.update { s ->
                    val list = (s.list as? Load.Ready)?.value?.map { if (it.loanId == renewed.loanId) renewed else it }
                    s.copy(list = list?.let { Load.Ready(it) } ?: s.list, busyId = null, confirmed = s.confirmed + renewed.loanId)
                }
            } catch (e: ApiException) {
                _state.update { it.copy(busyId = null, error = e.userMessage(), errorOffline = e is ApiException.Network) }
            }
        }
    }

    /** Says a book is lost or damaged. A librarian confirms it, so nothing is charged here. */
    fun report(loan: Loan, kind: ReportKind) = changeReport(loan) { repo.report(loan.loanId, kind) }

    /** The member found the book. */
    fun withdrawReport(loan: Loan) = changeReport(loan) { repo.withdrawReport(loan.loanId) }

    private fun changeReport(loan: Loan, change: suspend () -> Unit) {
        if (_state.value.busyId != null || _payingFineId.value != null) return
        _state.update { it.copy(busyId = loan.loanId, error = null, errorOffline = false) }
        viewModelScope.launch {
            try {
                change()
            } catch (e: ApiException) {
                _state.update { it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network) }
            }
            // Whatever happened (a lost answer, a librarian got there first), the server's list is the truth.
            try {
                val loans = repo.loans()
                _state.update { it.copy(list = Load.Ready(loans)) }
            } catch (_: ApiException) {
                // The list stays; the next refresh asks again.
            }
            _state.update { it.copy(busyId = null) }
        }
    }

    /** Loads the latest wallet balance and opens the payment confirmation dialog for [fine]. */
    fun requestPayFine(fine: Fine, title: String? = null) {
        if (_payingFineId.value != null || _state.value.busyId != null) return
        _payingFineId.value = fine.fineId
        _state.update { it.copy(error = null) }
        _paidAmount.value = null
        viewModelScope.launch {
            try {
                val freshWallet = repo.wallet()
                _wallet.value = freshWallet
                _pendingFine.value = PendingFinePay(fine, title, freshWallet.balanceVnd)
            } catch (e: ApiException) {
                _state.update { it.copy(error = e.userMessage()) }
            } finally {
                _payingFineId.value = null
            }
        }
    }

    fun dismissPayFine() {
        _pendingFine.value = null
    }

    fun confirmPayFine() {
        val pending = _pendingFine.value ?: return
        payFine(pending, afterStepUp = false)
    }

    /** The password login worked: the payment the card session was refused runs again, once. */
    fun stepUpDone() {
        _needsPassword.value = false
        val pending = stepUpFine ?: return
        stepUpFine = null
        payFine(pending, afterStepUp = true)
    }

    fun stepUpDismissed() {
        stepUpFine = null
        _needsPassword.value = false
    }

    private fun payFine(pending: PendingFinePay, afterStepUp: Boolean) {
        if (_payingFineId.value != null) return
        _pendingFine.value = null
        _payingFineId.value = pending.fine.fineId
        _state.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                repo.payFineFromBalance(pending.fine.fineId)
                _paidAmount.value = pending.fine.amountVnd
                refreshAfterFineChange()
            } catch (e: ApiException) {
                if (!afterStepUp && e is ApiException.Http && e.code == ErrorCode.STEP_UP_REQUIRED) {
                    stepUpFine = pending
                    _needsPassword.value = true
                } else {
                    _state.update { it.copy(error = e.userMessage()) }
                    refreshAfterFineChange()
                }
            } finally {
                _payingFineId.value = null
            }
        }
    }

    private suspend fun refreshAfterFineChange() {
        _fines.value = try { repo.fines() } catch (_: ApiException) { _fines.value }
        _wallet.value = try { repo.wallet() } catch (_: ApiException) { _wallet.value }
        try {
            val loans = repo.loans()
            _state.update { it.copy(list = Load.Ready(loans)) }
        } catch (_: ApiException) {
            // Keep existing loans visible if follow-up refresh hits a transient failure.
        }
    }
}

/**
 * The member's loans, built to the board `Loans`: two figures (books on loan, unpaid fines), then one glass card per book with its
 * cover, due date and a renew button; an overdue book gets an orange edge, an icon and its fine, and no button.
 * Not shown, because the API has no such data: the limit of loans at once ("/ tối đa 5"), the author.
 */
@Composable
fun LoansScreen() {
    val vm = appViewModel { LoansViewModel(it.repository) }
    val state by vm.state.collectAsStateWithLifecycle()
    val fines by vm.fines.collectAsStateWithLifecycle()
    val finesError by vm.finesError.collectAsStateWithLifecycle()
    val pendingFine by vm.pendingFine.collectAsStateWithLifecycle()
    val payingFineId by vm.payingFineId.collectAsStateWithLifecycle()
    val paidAmount by vm.paidAmount.collectAsStateWithLifecycle()
    val needsPassword by vm.needsPassword.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var reportingId by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    RefreshBox(refreshing, onRefresh = { vm.refresh(pulled = true) }) {
        LoadView(state.list, onRetry = vm::load, loading = { SkeletonList(modifier = Modifier.fillMaxSize()) }) { loans ->
            val rise = rememberRiseIn()
            val unpaidFines = fines?.filter { it.paidAt == null }.orEmpty()
            val owed = if (fines == null) null else unpaidFines.sumOf { it.amountVnd }
            val loanIds = loans.map { it.loanId }.toSet()
            val standaloneUnpaidFines = unpaidFines.filter { it.loanId !in loanIds }
            val selected = loans.firstOrNull { it.loanId == selectedId } ?: loans.firstOrNull()
            val canTap = state.busyId == null && payingFineId == null
            val listContent: @Composable (Boolean) -> Unit = { twoPane ->
                LazyColumn(
                    Modifier.fillMaxSize(), state = rememberPreparedListState(), contentPadding = pagePadding(GlassSize.page, Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    state.error?.let { err -> item { ErrorBanner(err, offline = state.errorOffline, onRetry = { vm.refresh(pulled = true) }) } }
                    finesError?.let { (err, offline) -> item { ErrorBanner(err, offline = offline, onRetry = { vm.refresh(pulled = true) }) } }
                    paidAmount?.let { amount ->
                        item {
                            Text(
                                stringResource(R.string.loans_pay_done, formatVnd(amount)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.shelfTap.ok,
                            )
                        }
                    }
                    if (loans.isEmpty() && (owed ?: 0L) == 0L) {
                        item { EmptyState(R.string.loans_empty, R.string.loans_empty_hint, Modifier.fillParentMaxSize()) }
                    } else {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                                StatTile(stringResource(R.string.loans_count_label), loans.size.toString(), Modifier.weight(1f))
                                if (owed != null) {
                                    val c = MaterialTheme.shelfTap
                                    val owing = owed > 0
                                    StatTile(
                                        stringResource(R.string.loans_fines_label), formatVnd(owed), Modifier.weight(1f),
                                        container = if (owing) c.dangerBg else c.surface, labelColor = if (owing) c.danger else c.ink3, valueColor = if (owing) c.danger else c.ink,
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(loans, key = { _, it -> it.loanId }) { index, loan ->
                        val loanUnpaid = unpaidFines.filter { it.loanId == loan.loanId }
                        LoanCard(
                            loan,
                            fine = loanUnpaid.sumOf { it.amountVnd },
                            unpaidFine = loanUnpaid.firstOrNull(),
                            payingFineId = payingFineId,
                            renewing = state.busyId == loan.loanId,
                            renewed = loan.loanId in state.confirmed,
                            canTap = canTap,
                            onRenew = { vm.renew(loan) },
                            onPayFine = { f -> vm.requestPayFine(f, loan.title) },
                            onReport = { reportingId = loan.loanId },
                            onWithdraw = { vm.withdrawReport(loan) },
                            modifier = Modifier.then(itemMotion()).riseIn(index, rise),
                            // Beside a detail pane the card is also a button that chooses its loan.
                            selected = twoPane && loan.loanId == selected?.loanId, onSelect = if (twoPane) ({ selectedId = loan.loanId }) else null,
                        )
                    }
                    itemsIndexed(standaloneUnpaidFines, key = { _, it -> "fine-${it.fineId}" }) { _, fine ->
                        StandaloneFineCard(
                            fine = fine,
                            paying = payingFineId == fine.fineId,
                            enabled = canTap,
                            onPay = { vm.requestPayFine(fine, null) },
                        )
                    }
                }
            }
            if (loans.isEmpty()) {
                listContent(false)
            } else {
                TwoPane(
                    detailTitle = stringResource(R.string.loans_detail_title), list = listContent,
                    detail = {
                        selected?.let { loan ->
                            val loanUnpaid = unpaidFines.filter { it.loanId == loan.loanId }
                            LoanDetail(
                                loan,
                                fine = loanUnpaid.sumOf { it.amountVnd },
                                unpaidFine = loanUnpaid.firstOrNull(),
                                payingFineId = payingFineId,
                                renewing = state.busyId == loan.loanId,
                                renewed = loan.loanId in state.confirmed,
                                canTap = canTap,
                                onRenew = { vm.renew(loan) },
                                onPayFine = { f -> vm.requestPayFine(f, loan.title) },
                                onReport = { reportingId = loan.loanId },
                                onWithdraw = { vm.withdrawReport(loan) },
                            )
                        }
                    },
                )
            }
        }
    }

    if (needsPassword) StepUpDialog(onDismiss = vm::stepUpDismissed, onDone = vm::stepUpDone)
    (state.list as? Load.Ready)?.value?.firstOrNull { it.loanId == reportingId && it.report == null }?.let { loan ->
        ReportDialog(
            loan,
            onConfirm = { kind -> vm.report(loan, kind); reportingId = null },
            onDismiss = { reportingId = null },
        )
    }
    pendingFine?.let { pending ->
        PayFineConfirmDialog(
            pending = pending,
            onConfirm = vm::confirmPayFine,
            onDismiss = vm::dismissPayFine,
        )
    }
}

/** The pane beside the list: the loan's cover and title, when it is due and how many days are left, and the renew button. */
@Composable
private fun LoanDetail(
    loan: Loan,
    fine: Long,
    unpaidFine: Fine?,
    payingFineId: String?,
    renewing: Boolean,
    renewed: Boolean,
    canTap: Boolean,
    onRenew: () -> Unit,
    onPayFine: (Fine) -> Unit,
    onReport: () -> Unit,
    onWithdraw: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    val overdue = isOverdue(loan.dueAt)
    val days = daysToDue(loan.dueAt)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2)) {
        TextCover(loan.title, Modifier.size(GlassSize.loanCoverWidth, GlassSize.loanCoverHeight), RoundedCornerShape(Spacing.m))
        Text(loan.title, style = ShelfTapText.detailTitle, modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
        StatTile(stringResource(R.string.loans_detail_due), formatDay(loan.dueAt), Modifier.weight(1f))
        val left = when {
            overdue -> days?.let { -it }?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.loans_overdue_days, it, it) } ?: stringResource(R.string.loans_overdue)
            days == 0 -> stringResource(R.string.loans_detail_today)
            days != null -> pluralStringResource(R.plurals.loans_days_left, days, days)
            else -> "-"
        }
        StatTile(
            stringResource(R.string.loans_detail_left), left, Modifier.weight(1f),
            container = if (overdue) c.dangerBg else c.surface, labelColor = if (overdue) c.danger else c.ink3, valueColor = if (overdue) c.danger else c.ink,
        )
    }
    LoanCodeAndReport(loan)
    if (overdue) {
        Text(
            overdueWords(stringResource(R.string.loans_overdue), fine, loan),
            style = MaterialTheme.typography.labelLarge, color = c.danger,
        )
        Text(stringResource(R.string.loans_overdue_note), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
    } else if (loan.report == null) {
        if (loan.renewable || renewed) {
            RenewButton(loan.title, renewing, renewed, enabled = canTap && !renewed, onClick = onRenew)
        } else {
            Text(stringResource(R.string.err_renewal_not_allowed), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        }
    }
    if (unpaidFine != null) {
        PayFineButton(
            fine = unpaidFine,
            title = loan.title,
            paying = payingFineId == unpaidFine.fineId,
            enabled = canTap,
            onClick = { onPayFine(unpaidFine) },
        )
    }
    ReportButton(loan, onReport, onWithdraw)
}

/** The loan's ticket code and, while a librarian has not decided, what the member reported. */
@Composable
private fun LoanCodeAndReport(loan: Loan) {
    val c = MaterialTheme.shelfTap
    loan.ticketCode?.let { Text(stringResource(R.string.ticket_code, it), style = MaterialTheme.typography.bodySmall, color = c.ink2) }
    loan.report?.let {
        Text(
            stringResource(if (it.kind == ReportKind.LOST) R.string.loans_reported_lost else R.string.loans_reported_damaged),
            style = MaterialTheme.typography.labelLarge, color = c.warn,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** "Lost / damaged", or "I found it" for the member's own report. Nothing on a server without the report route (it sends no price). */
@Composable
private fun ReportButton(loan: Loan, onReport: () -> Unit, onWithdraw: () -> Unit) {
    val report = loan.report
    // Outlined, so it reads as a button and stays second to the card's main one, on the same left edge.
    val outlined = Modifier.padding(top = Spacing.xs)
    if (report == null) {
        if (loan.replacementVnd > 0) OutlinePill(stringResource(R.string.loans_report), onReport, outlined)
    } else if (report.source == ReportSource.MEMBER) {
        OutlinePill(stringResource(R.string.loans_report_found), onWithdraw, outlined)
    }
}

/** Lost or damaged, with the most it can cost shown before the member sends it. */
@Composable
private fun ReportDialog(loan: Loan, onConfirm: (ReportKind) -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.shelfTap
    var kind by rememberSaveable { mutableStateOf<ReportKind?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.loans_report)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(loan.title, style = MaterialTheme.typography.titleSmall)
                ReportKind.entries.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.touch)
                            .selectable(selected = kind == choice, role = Role.RadioButton, onClick = { kind = choice }),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = kind == choice, onClick = null)
                        Text(stringResource(if (choice == ReportKind.LOST) R.string.loans_report_lost else R.string.loans_report_damaged))
                    }
                }
                Text(stringResource(R.string.loans_report_max, formatVnd(loan.replacementVnd)), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.loans_report_note), style = MaterialTheme.typography.bodySmall, color = c.ink2)
            }
        },
        confirmButton = {
            TextButton(onClick = { kind?.let(onConfirm) }, enabled = kind != null) { Text(stringResource(R.string.loans_report_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** What a charge is for. */
internal fun fineKindLabel(kind: FineKind): Int = when (kind) {
    FineKind.OVERDUE -> R.string.fine_overdue
    FineKind.LOST -> R.string.fine_lost
    FineKind.DAMAGED -> R.string.fine_damaged
}

@Composable
private fun LoanCard(
    loan: Loan,
    fine: Long,
    unpaidFine: Fine?,
    payingFineId: String?,
    renewing: Boolean,
    renewed: Boolean,
    canTap: Boolean,
    onRenew: () -> Unit,
    onPayFine: (Fine) -> Unit,
    onReport: () -> Unit,
    onWithdraw: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onSelect: (() -> Unit)? = null,
) {
    val c = MaterialTheme.shelfTap
    val overdue = isOverdue(loan.dueAt)
    val days = daysToDue(loan.dueAt)
    val shape = RoundedCornerShape(Radius.panel)
    Row(
        modifier.fillMaxWidth().then(if (onSelect != null) Modifier.pressable(shape, onSelect, role = null, row = true) else Modifier.clip(shape)).background(c.glass.copy(alpha = LOAN_FILL))
            .then(if (overdue) Modifier.border(BorderStroke(OVERDUE_BORDER, overdueEdge), shape) else if (selected) Modifier.border(BorderStroke(Radius.hairline * 2, c.ink3), shape) else Modifier)
            .padding(Spacing.m + Spacing.xs / 2),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2),
    ) {
        TextCover(loan.title, Modifier.size(GlassSize.loanCoverWidth, GlassSize.loanCoverHeight), RoundedCornerShape(Spacing.m))
        Column(Modifier.weight(1f).heightIn(min = GlassSize.loanCoverHeight), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(loan.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (overdue) {
                // Overdue is said in words and with an icon, not only by the colour of the edge.
                val late = days?.let { -it }?.takeIf { it > 0 }
                val words = if (late != null) pluralStringResource(R.plurals.loans_overdue_days, late, late) else stringResource(R.string.loans_overdue)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
                    LucideIcon(LucideIcons.CircleAlert, tint = c.danger, size = Spacing.l)
                    Text(
                        overdueWords(words, fine, loan),
                        style = MaterialTheme.typography.labelLarge, color = c.danger,
                    )
                }
            } else {
                val due = formatDay(loan.dueAt)
                Text(
                    when {
                        renewed -> stringResource(R.string.loans_due_new, due)
                        days == null -> stringResource(R.string.loans_due_plain, due)
                        days == 0 -> stringResource(R.string.loans_due_today, due)
                        else -> stringResource(R.string.loans_due_left, due, days)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            LoanCodeAndReport(loan)
            if (onSelect != null) {
                // Beside a detail pane the card only chooses its loan; the action button is in the pane (one button per loan, not two).
            } else if (unpaidFine != null) {
                Spacer(Modifier.weight(1f))
                PayFineButton(
                    fine = unpaidFine,
                    title = loan.title,
                    paying = payingFineId == unpaidFine.fineId,
                    enabled = canTap,
                    onClick = { onPayFine(unpaidFine) },
                )
            } else if (loan.report != null) {
                // Nothing to renew while a report is open.
            } else if (loan.renewable || renewed) {
                Spacer(Modifier.weight(1f))
                RenewButton(loan.title, renewing, renewed, enabled = canTap && !renewed, onClick = onRenew)
            } else {
                Text(
                    stringResource(if (overdue) R.string.loans_overdue_note else R.string.err_renewal_not_allowed),
                    style = MaterialTheme.typography.bodySmall, color = c.ink2,
                )
            }
            if (onSelect == null) ReportButton(loan, onReport, onWithdraw)
        }
    }
}

/** "Overdue N days" with its fine: the recorded one, or while the book is still out the server's estimate ("so far"). */
@Composable
private fun overdueWords(words: String, fine: Long, loan: Loan): String = when {
    fine > 0 -> stringResource(R.string.loans_overdue_fine, words, formatVnd(fine))
    loan.fineDueVnd > 0 -> stringResource(R.string.loans_overdue_fine_est, words, formatVnd(loan.fineDueVnd))
    else -> words
}

@Composable
private fun StandaloneFineCard(fine: Fine, paying: Boolean, enabled: Boolean, onPay: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val shape = RoundedCornerShape(Radius.panel)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.glass.copy(alpha = LOAN_FILL))
            .border(BorderStroke(OVERDUE_BORDER, overdueEdge), shape)
            .padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            LucideIcon(LucideIcons.CircleAlert, tint = c.danger, size = Spacing.l)
            Text(stringResource(R.string.loans_unpaid_fine_card), style = MaterialTheme.typography.titleMedium)
        }
        Text(stringResource(R.string.loans_fine_amount, stringResource(fineKindLabel(fine.kind)), formatVnd(fine.amountVnd)), style = MaterialTheme.typography.bodyMedium, color = c.danger)
        PayFineButton(fine = fine, title = null, paying = paying, enabled = enabled, onClick = onPay)
    }
}

@Composable
private fun PayFineButton(fine: Fine, title: String?, paying: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val source = remember { MutableInteractionSource() }
    val fill = if (paying) busyFill else c.primary
    val ink = if (paying) Color.White else c.onPrimary
    val label = stringResource(if (paying) R.string.busy_dots else R.string.loans_pay_fine)
    val description = if (title != null) stringResource(R.string.loans_pay_fine_for, formatVnd(fine.amountVnd), title) else label
    Row(
        Modifier.heightIn(min = GlassSize.renewButton).pressScale(source).clip(CircleShape).background(fill)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.l + Spacing.xs / 2, vertical = Spacing.s)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(LucideIcons.Wallet, tint = ink, size = GlassSize.menuIcon)
        Text(label, style = MaterialTheme.typography.titleSmall, color = ink)
    }
}

@Composable
private fun PayFineConfirmDialog(pending: PendingFinePay, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val enough = pending.balanceVnd >= pending.fine.amountVnd
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.loans_pay_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                pending.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                Text(stringResource(fineKindLabel(pending.fine.kind)), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.loans_pay_confirm_body, formatVnd(pending.fine.amountVnd), formatVnd(pending.balanceVnd)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!enough) {
                    Text(stringResource(R.string.loans_pay_insufficient), style = MaterialTheme.typography.bodySmall, color = c.danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = enough) {
                Text(stringResource(R.string.loans_pay_confirm_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** The renew pill: dark, then grey while the request is on its way, then green only after the server confirmed (the clock turns into a ticked calendar). */
@Composable
private fun RenewButton(title: String, renewing: Boolean, renewed: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.shelfTap
    val source = remember { MutableInteractionSource() }
    val (fill, ink) = when {
        renewed -> okFill to Color.White
        renewing -> busyFill to Color.White
        else -> c.primary to c.onPrimary
    }
    val description = stringResource(if (renewed) R.string.loans_renewed_for else R.string.loans_renew_for, title)
    Row(
        Modifier.heightIn(min = GlassSize.renewButton).pressScale(source).clip(CircleShape).background(fill)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.l + Spacing.xs / 2, vertical = Spacing.s)
            // Two "Renew" buttons read the same otherwise; the outcome is announced when it changes.
            .semantics { contentDescription = description; liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        MorphIcon(LucideMorphs.ClockToCalendarCheck, toEnd = renewed, tint = ink)
        Text(
            stringResource(when { renewed -> R.string.loans_renewed; renewing -> R.string.busy_dots; else -> R.string.loans_renew }),
            style = MaterialTheme.typography.titleSmall, color = ink,
        )
    }
}
