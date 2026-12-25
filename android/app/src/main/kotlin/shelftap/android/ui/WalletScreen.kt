package shelftap.android.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.Bill
import shelftap.android.api.BillKind
import shelftap.android.api.Bills
import shelftap.android.api.FineKind
import shelftap.android.api.ErrorCode
import shelftap.android.api.Topup
import shelftap.android.api.TopupStatus
import shelftap.android.api.Wallet
import shelftap.android.api.WalletTx
import shelftap.android.api.WalletTxKind
import shelftap.android.data.Repository
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.AccountSize
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.okFill
import shelftap.android.ui.theme.shelfTap

class WalletViewModel(
    private val repo: Repository,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
) : ViewModel() {
    data class UiState(
        val wallet: Load<Wallet> = Load.Loading,
        val amountInput: String = DEFAULT_AMOUNT_VND.toString(),
        val amountError: UiText? = null,
        val creatingTopup: Boolean = false,
        val topup: Topup? = null,
        val topupError: UiText? = null,
        /** A card session may not spend (403 STEP_UP_REQUIRED): the password dialog is open and the top-up runs once more after it. */
        val needsPassword: Boolean = false,
        /** A later ask for the balance failed: the figures stay and this is said above them, as on the loans. */
        val refreshError: UiText? = null,
        val refreshOffline: Boolean = false,
        /** What is owed now. Null before the first answer, and on a server without bills (then nothing is shown). */
        val bills: Bills? = null,
        val billsError: UiText? = null,
        val paying: Boolean = false,
        /** Why the last "pay all" or "top up the rest" did not happen. */
        val payError: UiText? = null,
        /** The amount the last "pay all" took from the balance. */
        val paidVnd: Long? = null,
    ) {
        /** A money request is on its way: every money button is off, so nothing is sent twice. */
        val moneyBusy: Boolean get() = creatingTopup || paying
    }

    /** What a card session was refused and runs once more after the password. */
    private enum class Money { TOPUP, SETTLE, PAY }

    private var afterPassword: Money? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pollJob: Job? = null
    internal val walletFetches = Fetches(viewModelScope)
    /** True while a pull-to-refresh runs (the indicator). */
    val refreshing: StateFlow<Boolean> = walletFetches.pulling
    private var visible = false

    init {
        load()
    }

    /** Loads from scratch: the skeleton shows until the answer comes. The first load and the retry button. */
    fun load() {
        _state.update { it.copy(wallet = Load.Loading, refreshError = null, refreshOffline = false) }
        walletFetches.restart {
            val loaded = try { Load.Ready(repo.wallet()) } catch (e: ApiException) { e.toFailed() }
            if (loaded is Load.Ready) fetchBills()
            _state.update { it.copy(wallet = loaded) }
        }
    }

    /**
     * Asks the server again each time the screen comes into view (opened from the menu, or the app back in front): the view model
     * lives as long as the session, and money also moves at the kiosk and the desk, so a balance kept from earlier would be stale.
     * The figures stay on screen while it asks; a failure keeps them and says why above them (the next pull or return asks again), as
     * the loans do. Does nothing while a load is still running (the first load and this one both start on opening).
     * [pulled]: the member pulled the list down, and the indicator turns while it asks.
     */
    fun refreshWallet(pulled: Boolean = false) {
        if (_state.value.wallet !is Load.Ready) {
            if (!walletFetches.running) load()
            return
        }
        walletFetches.again(pulled) { refreshWalletQuietly() }
    }

    /** A failure keeps the bills already shown and says why. */
    private suspend fun fetchBills() {
        try {
            val bills = repo.bills()
            _state.update { it.copy(bills = bills, billsError = null) }
        } catch (e: ApiException) {
            _state.update { it.copy(billsError = e.userMessage()) }
        }
    }

    fun onAmountChange(raw: String) {
        val digitsOnly = raw.filter { it.isDigit() }
        _state.update { it.copy(amountInput = digitsOnly, amountError = null) }
    }

    fun selectPreset(amountVnd: Long) {
        _state.update { it.copy(amountInput = amountVnd.toString(), amountError = null) }
    }

    fun createTopup() = createTopup(settle = false, afterStepUp = false)

    /** Tops up exactly what the balance is short; the server pays the bills when that is paid. */
    fun settleByTopup() = createTopup(settle = true, afterStepUp = false)

    private fun createTopup(settle: Boolean, afterStepUp: Boolean) {
        if (_state.value.moneyBusy) return
        val amount = _state.value.amountInput.trim().toLongOrNull()
        if (!settle && (amount == null || amount !in MIN_TOPUP_VND..MAX_TOPUP_VND)) {
            _state.update { it.copy(amountError = uiText(R.string.wallet_topup_invalid_amount)) }
            return
        }
        stopPolling()
        _state.update { it.copy(creatingTopup = true, amountError = null, topupError = null, payError = null, paidVnd = null) }
        viewModelScope.launch {
            try {
                val created = if (settle) repo.createSettleTopup() else repo.createTopup(amount!!)
                _state.update { it.copy(creatingTopup = false, topup = created, topupError = null) }
                if (created.status == TopupStatus.PENDING && visible) {
                    startPolling(created.topupId)
                } else if (created.status == TopupStatus.PAID) {
                    refreshWalletQuietly()
                }
            } catch (e: ApiException) {
                if (!afterStepUp && e is ApiException.Http && e.code == ErrorCode.STEP_UP_REQUIRED) {
                    afterPassword = if (settle) Money.SETTLE else Money.TOPUP
                    _state.update { it.copy(creatingTopup = false, needsPassword = true) }
                } else if (settle) {
                    _state.update { it.copy(creatingTopup = false, payError = e.userMessage()) }
                    // 409: nothing is short any more (paid at the desk, or the balance grew).
                    refreshWalletQuietly()
                } else {
                    _state.update { it.copy(creatingTopup = false, topupError = e.userMessage()) }
                }
            }
        }
    }

    /** Pays every bill from the balance, all or nothing. */
    fun payAll() = payAll(afterStepUp = false)

    private fun payAll(afterStepUp: Boolean) {
        if (_state.value.moneyBusy) return
        val owed = _state.value.bills?.totalVnd ?: return
        _state.update { it.copy(paying = true, payError = null, paidVnd = null) }
        viewModelScope.launch {
            try {
                val left = repo.payBills()
                _state.update { it.copy(bills = left, billsError = null, paidVnd = owed) }
                refreshWalletQuietly()
            } catch (e: ApiException) {
                if (!afterStepUp && e is ApiException.Http && e.code == ErrorCode.STEP_UP_REQUIRED) {
                    afterPassword = Money.PAY
                    _state.update { it.copy(needsPassword = true) }
                } else {
                    _state.update { it.copy(payError = e.userMessage()) }
                    // The balance or the bills may have moved (or the answer was lost): ask what is true now.
                    refreshWalletQuietly()
                }
            } finally {
                _state.update { it.copy(paying = false) }
            }
        }
    }

    /** The password login worked: what the card session was refused runs again, once. */
    fun stepUpDone() {
        _state.update { it.copy(needsPassword = false) }
        val refused = afterPassword ?: return
        afterPassword = null
        when (refused) {
            Money.TOPUP -> createTopup(settle = false, afterStepUp = true)
            Money.SETTLE -> createTopup(settle = true, afterStepUp = true)
            Money.PAY -> payAll(afterStepUp = true)
        }
    }

    fun stepUpDismissed() {
        afterPassword = null
        _state.update { it.copy(needsPassword = false) }
    }

    fun dismissTopup() {
        stopPolling()
        _state.update { it.copy(topup = null, topupError = null) }
    }

    /** Starts polling when visible and a PENDING top-up is shown; cancels immediately when leaving or paused. */
    fun setScreenVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) {
            stopPolling()
            return
        }
        val active = _state.value.topup
        if (active != null && active.status == TopupStatus.PENDING && pollJob?.isActive != true) {
            startPolling(active.topupId)
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun startPolling(topupId: String) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(pollIntervalMs)
                val updated = try {
                    repo.topup(topupId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiException) {
                    _state.update { it.copy(topupError = e.userMessage()) }
                    if (e is ApiException.Http && (
                            e.code == ErrorCode.NOT_FOUND ||
                                e.code == ErrorCode.TOKEN_INVALID ||
                                e.code == ErrorCode.TOKEN_REUSED
                            )
                    ) {
                        break
                    }
                    continue
                }
                _state.update { it.copy(topup = updated, topupError = null) }
                if (updated.status != TopupStatus.PENDING) {
                    if (updated.status == TopupStatus.PAID) {
                        refreshWalletQuietly()
                    }
                    break
                }
            }
            pollJob = null
        }
    }

    private suspend fun refreshWalletQuietly() {
        try {
            val fresh = repo.wallet()
            fetchBills()
            _state.update { it.copy(wallet = Load.Ready(fresh), refreshError = null, refreshOffline = false) }
        } catch (e: ApiException) {
            _state.update { it.copy(refreshError = e.userMessage(), refreshOffline = e is ApiException.Network) }
        }
    }

    override fun onCleared() {
        stopPolling()
        super.onCleared()
    }

    companion object {
        const val MIN_TOPUP_VND = 10_000L
        const val MAX_TOPUP_VND = 2_000_000L
        const val DEFAULT_AMOUNT_VND = 100_000L
        const val POLL_INTERVAL_MS = 3_000L
        val PRESET_AMOUNTS = listOf(50_000L, 100_000L, 200_000L, 500_000L)
    }
}

private const val CARD_FILL = 0.8f
private const val PRESET_OUTLINE_ALPHA = 0.2f

private object WalletSize {
    val qrCode = 200.dp
}

/** Renders a QR code bitmap with a 4-module white quiet zone using ZXing's core encoder. */
internal fun encodeQrBitmap(payload: String, modulePx: Int = 8, quietModules: Int = 4): Bitmap? {
    if (payload.isEmpty()) return null
    val matrix = try {
        QRCodeWriter().encode(
            payload,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    } catch (_: Exception) {
        return null
    }
    val w = matrix.width
    val h = matrix.height
    val totalW = (w + quietModules * 2) * modulePx
    val totalH = (h + quietModules * 2) * modulePx
    val pixels = IntArray(totalW * totalH) { AndroidColor.WHITE }
    for (my in 0 until h) {
        for (mx in 0 until w) {
            if (matrix[mx, my]) {
                val startX = (mx + quietModules) * modulePx
                val startY = (my + quietModules) * modulePx
                for (py in startY until startY + modulePx) {
                    val rowOffset = py * totalW
                    for (px in startX until startX + modulePx) {
                        pixels[rowOffset + px] = AndroidColor.BLACK
                    }
                }
            }
        }
    }
    return Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, totalW, 0, 0, totalW, totalH)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WalletScreen() {
    val vm = appViewModel { WalletViewModel(it.repository) }
    val state by vm.state.collectAsStateWithLifecycle()
    if (state.needsPassword) StepUpDialog(onDismiss = vm::stepUpDismissed, onDone = vm::stepUpDone)

    LifecycleResumeEffect(Unit) {
        vm.refreshWallet()
        vm.setScreenVisible(true)
        onPauseOrDispose { vm.setScreenVisible(false) }
    }

    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    RefreshBox(refreshing, onRefresh = { vm.refreshWallet(pulled = true) }) {
        LoadView(state.wallet, onRetry = vm::load, loading = { SkeletonList(modifier = Modifier.fillMaxSize()) }) { wallet ->
            LazyColumn(
                Modifier.fillMaxSize(),
                state = rememberPreparedListState(),
                contentPadding = pagePadding(GlassSize.page, Spacing.s, top = BelowBand),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                state.refreshError?.let { item { ErrorBanner(it, offline = state.refreshOffline, onRetry = { vm.refreshWallet(pulled = true) }) } }
                if (state.bills != null || state.billsError != null) {
                    item(key = "bills") {
                        BillsSection(
                            state = state,
                            onPay = vm::payAll,
                            onSettle = vm::settleByTopup,
                            onDismissTopup = vm::dismissTopup,
                            onRetry = { vm.refreshWallet(pulled = true) },
                        )
                    }
                }
                item { WalletSummary(wallet) }
                // A settle top-up shows its QR with the bills, where it was asked for.
                if (state.topup?.settle != true) {
                    item {
                        TopupSection(
                            state = state,
                            onAmountChange = vm::onAmountChange,
                            onSelectPreset = vm::selectPreset,
                            onCreate = vm::createTopup,
                            onDismiss = vm::dismissTopup,
                            secondary = !state.bills?.items.isNullOrEmpty(),
                        )
                    }
                }
                item {
                    Text(
                        stringResource(R.string.wallet_tx_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = Spacing.xs),
                    )
                }
                if (wallet.transactions.isEmpty()) {
                    item {
                        EmptyState(R.string.wallet_tx_empty, modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.l))
                    }
                } else {
                    items(wallet.transactions, key = { it.txId }) { tx ->
                        WalletTxRow(tx)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopupSection(
    state: WalletViewModel.UiState,
    onAmountChange: (String) -> Unit,
    onSelectPreset: (Long) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
    secondary: Boolean,
) {
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(Radius.panel))
            .background(c.glass.copy(alpha = CARD_FILL))
            .padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(stringResource(R.string.wallet_topup_title), style = MaterialTheme.typography.titleMedium)
        val topup = state.topup
        if (topup == null) {
            Text(stringResource(R.string.wallet_topup_hint), style = MaterialTheme.typography.bodySmall, color = c.ink2)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                WalletViewModel.PRESET_AMOUNTS.forEach { preset ->
                    val selected = state.amountInput == preset.toString()
                    Box(
                        Modifier.heightIn(min = Spacing.touch)
                            .clip(CircleShape)
                            .background(if (selected) c.primary else c.surface)
                            .border(BorderStroke(Radius.hairline, c.ink.copy(alpha = PRESET_OUTLINE_ALPHA)), CircleShape)
                            .clickable(role = Role.Button) { onSelectPreset(preset) }
                            .padding(horizontal = Spacing.m, vertical = Spacing.s),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            formatVnd(preset),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) c.onPrimary else c.ink,
                        )
                    }
                }
            }
            LabeledField(
                label = stringResource(R.string.wallet_topup_amount_label),
                value = state.amountInput,
                onValueChange = onAmountChange,
                keyboardType = KeyboardType.Number,
                enabled = !state.creatingTopup,
                placeholder = WalletViewModel.DEFAULT_AMOUNT_VND.toString(),
            )
            ErrorText(state.amountError ?: state.topupError)
            val create = stringResource(if (state.creatingTopup) R.string.wallet_topup_creating else R.string.wallet_topup_create)
            // One main button on the page: while something is owed, that is the one in the bills, and this one is only outlined.
            if (secondary) {
                OutlinePill(create, onCreate, Modifier.fillMaxWidth(), enabled = !state.moneyBusy, ink = if (state.moneyBusy) c.ink2 else c.ink)
            } else {
                PillAction(create, onCreate, container = c.primary, ink = c.onPrimary, enabled = !state.moneyBusy)
            }
        } else {
            TopupActiveCard(topup = topup, error = state.topupError, onNewTopup = onDismiss)
        }
    }
}

/** "Cần thanh toán": each thing owed and what it is for, and one button that clears them all. */
@Composable
private fun BillsSection(
    state: WalletViewModel.UiState,
    onPay: () -> Unit,
    onSettle: () -> Unit,
    onDismissTopup: () -> Unit,
    onRetry: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    var asking by rememberSaveable { mutableStateOf(false) }
    val bills = state.bills
    val settleTopup = state.topup?.takeIf { it.settle }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(Radius.panel))
            .background(c.glass.copy(alpha = CARD_FILL))
            .padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(stringResource(R.string.bills_title), style = MaterialTheme.typography.titleMedium)
        state.billsError?.let { ErrorBanner(it, onRetry = onRetry) }
        state.paidVnd?.let {
            Text(
                stringResource(R.string.bills_paid, formatVnd(it)), style = MaterialTheme.typography.bodyMedium, color = c.ok,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (bills != null && bills.items.isEmpty()) {
            Text(stringResource(R.string.bills_none), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        } else if (bills != null) {
            bills.items.forEach { BillRow(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.bills_total), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(formatVnd(bills.totalVnd), style = MaterialTheme.typography.titleSmall, color = c.danger)
            }
        }
        ErrorText(state.payError)
        if (settleTopup != null) {
            TopupActiveCard(topup = settleTopup, error = state.topupError, onNewTopup = onDismissTopup)
        } else if (bills != null && bills.items.isNotEmpty()) {
            val covered = bills.shortfallVnd == 0L
            PillAction(
                label = when {
                    state.moneyBusy -> stringResource(R.string.busy_dots)
                    covered -> stringResource(R.string.bills_pay_balance)
                    else -> stringResource(R.string.bills_settle, formatVnd(bills.shortfallVnd))
                },
                onClick = { if (covered) asking = true else onSettle() },
                container = c.primary,
                ink = c.onPrimary,
                enabled = !state.moneyBusy,
            )
        }
    }
    if (asking && bills != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(stringResource(R.string.bills_confirm_title)) },
            text = { Text(stringResource(R.string.bills_confirm_body, formatVnd(bills.totalVnd), formatVnd(bills.balanceVnd))) },
            confirmButton = { TextButton(onClick = { asking = false; onPay() }) { Text(stringResource(R.string.bills_confirm_action)) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** What one bill is for. */
internal fun billLabel(bill: Bill): Int = when (bill.kind) {
    BillKind.ANNUAL_FEE -> R.string.bill_annual_fee
    BillKind.FINE -> fineKindLabel(bill.fineKind ?: FineKind.OVERDUE)
    BillKind.OTHER -> R.string.bill_other
}

@Composable
private fun BillRow(bill: Bill) {
    val c = MaterialTheme.shelfTap
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            Text(stringResource(billLabel(bill)), style = MaterialTheme.typography.titleSmall)
            bill.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            val discount = bill.discountPercent
            val list = bill.listPriceVnd
            if (discount != null && list != null) {
                Text(stringResource(R.string.bill_discount, formatVnd(list), discount), style = MaterialTheme.typography.bodySmall, color = c.ink2)
            }
            bill.since?.let { Text(stringResource(R.string.bill_since, formatLocalDate(it)), style = MaterialTheme.typography.bodySmall, color = c.ink2) }
        }
        Text(formatVnd(bill.amountVnd), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End)
    }
}

@Composable
private fun TopupActiveCard(topup: Topup, error: UiText?, onNewTopup: () -> Unit) {
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(formatVnd(topup.amountVnd), style = MaterialTheme.typography.headlineSmall)
        val (statusText, statusColor) = when (topup.status) {
            TopupStatus.PENDING -> stringResource(R.string.wallet_topup_pending) to c.warn
            TopupStatus.PAID -> stringResource(if (topup.settle) R.string.wallet_settle_paid else R.string.wallet_topup_paid, formatVnd(topup.amountVnd)) to c.ok
            TopupStatus.EXPIRED -> stringResource(R.string.wallet_topup_expired) to c.danger
        }
        Text(statusText, style = MaterialTheme.typography.titleSmall, color = statusColor, textAlign = TextAlign.Center)

        if (topup.status == TopupStatus.PENDING) {
            val qrBitmap by produceState<Bitmap?>(initialValue = null, key1 = topup.qrPayload) {
                value = withContext(Dispatchers.Default) { encodeQrBitmap(topup.qrPayload) }
            }
            qrBitmap?.let { bmp ->
                Box(
                    Modifier.clip(RoundedCornerShape(Radius.card))
                        .background(Color.White)
                        .padding(Spacing.m),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.wallet_topup_qr_description, formatVnd(topup.amountVnd)),
                        modifier = Modifier.size(WalletSize.qrCode),
                        filterQuality = FilterQuality.None,
                    )
                }
            }
            Text(
                stringResource(R.string.wallet_topup_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.ink2,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.wallet_topup_expires_at, formatDay(topup.expiresAt)),
                style = MaterialTheme.typography.bodySmall,
                color = c.ink3,
            )
        }

        ErrorText(error)

        if (topup.status == TopupStatus.PENDING) {
            TextAction(stringResource(R.string.action_cancel), onClick = onNewTopup)
        } else {
            PillAction(
                label = stringResource(if (topup.settle) R.string.action_done else R.string.wallet_topup_new),
                onClick = onNewTopup,
                container = if (topup.status == TopupStatus.PAID) okFill else c.primary,
                ink = if (topup.status == TopupStatus.PAID) Color.White else c.onPrimary,
            )
        }
    }
}

/** True when the annual fee is past due: the day it is paid until lies before today. The same rule as the kiosk (`Wallet.feeDue`). */
internal fun feeOverdue(feePaidUntil: String?, today: LocalDate = LocalDate.now()): Boolean =
    try { feePaidUntil != null && LocalDate.parse(feePaidUntil).isBefore(today) } catch (_: DateTimeParseException) { false }

private val DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

/** A transaction time (ISO instant) in the phone's time zone, with the minute. */
internal fun formatDayTime(iso: String, zone: ZoneId = ZoneId.systemDefault()): String =
    try { Instant.parse(iso).atZone(zone).format(DAY_TIME) } catch (_: DateTimeParseException) { iso }

/** An amount with its direction: "+50.000 ₫" for money in, "−20.000 ₫" (a real minus sign) for money out. */
internal fun formatSignedVnd(amount: Long): String = when {
    amount > 0 -> "+" + formatVnd(amount)
    amount < 0 -> "\u2212" + formatVnd(abs(amount))
    else -> formatVnd(0)
}

/** What the member reads for a ledger kind (the same words as the kiosk); a kind this app does not know gets a neutral name. */
internal fun walletKindLabel(kind: WalletTxKind): Int = when (kind) {
    WalletTxKind.TOPUP_QR -> R.string.wallet_tx_topup_qr
    WalletTxKind.TOPUP_CASH -> R.string.wallet_tx_topup_cash
    WalletTxKind.ANNUAL_FEE -> R.string.wallet_tx_annual_fee
    WalletTxKind.FINE_PAYMENT -> R.string.wallet_tx_fine_payment
    WalletTxKind.REFUND_CASH -> R.string.wallet_tx_refund_cash
    WalletTxKind.CHARGE_REFUND -> R.string.wallet_tx_charge_refund
    WalletTxKind.OTHER -> R.string.wallet_tx_other
}

/**
 * Balance and annual fee in two figures. A member with no fee (STAFF) sees "Free"; an overdue fee turns its figure red and says
 * in words, with an icon, what happens next, like the kiosk does; otherwise the figure is the day the fee is paid until.
 */
@Composable
private fun WalletSummary(wallet: Wallet) {
    val c = MaterialTheme.shelfTap
    val overdue = wallet.annualFeeVnd > 0 && feeOverdue(wallet.feePaidUntil)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
            StatTile(stringResource(R.string.wallet_balance_label), formatVnd(wallet.balanceVnd), Modifier.weight(1f))
            when {
                wallet.annualFeeVnd == 0L ->
                    StatTile(stringResource(R.string.wallet_fee_label), stringResource(R.string.wallet_fee_free), Modifier.weight(1f))
                overdue -> StatTile(
                    stringResource(R.string.wallet_fee_label), stringResource(R.string.wallet_fee_unpaid), Modifier.weight(1f),
                    container = c.dangerBg, labelColor = c.danger, valueColor = c.danger,
                )
                else -> StatTile(
                    stringResource(R.string.wallet_fee_paid_until), formatLocalDate(wallet.feePaidUntil), Modifier.weight(1f),
                )
            }
        }
        if (overdue) {
            // Said in words and with an icon, not only by the colour of the figure.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs + Spacing.xs / 2)) {
                LucideIcon(LucideIcons.CircleAlert, tint = c.danger, size = Spacing.l)
                Text(
                    stringResource(R.string.wallet_fee_due_note, formatVnd(wallet.annualFeeVnd)),
                    style = MaterialTheme.typography.labelLarge, color = c.danger,
                )
            }
        } else if (wallet.annualFeeVnd > 0) {
            Text(
                stringResource(R.string.wallet_fee_per_year, formatVnd(wallet.annualFeeVnd)),
                style = MaterialTheme.typography.bodySmall, color = c.ink2,
            )
        }
    }
}

/** One ledger row. TalkBack reads it as one sentence, with "plus" or "minus" in words instead of a sign. */
@Composable
private fun WalletTxRow(tx: WalletTx) {
    val c = MaterialTheme.shelfTap
    val label = stringResource(walletKindLabel(tx.kind))
    val amountText = formatSignedVnd(tx.amountVnd)
    val day = formatDayTime(tx.at)
    val after = formatVnd(tx.balanceAfter)
    val spoken = stringResource(
        R.string.wallet_tx_description, label,
        stringResource(if (tx.amountVnd < 0) R.string.wallet_debit else R.string.wallet_credit, formatVnd(abs(tx.amountVnd))), day, after,
    )
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = AccountSize.rowTall)
            .clip(RoundedCornerShape(Radius.card))
            .background(c.glass.copy(alpha = CARD_FILL))
            .padding(horizontal = Spacing.l, vertical = Spacing.m)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 2)
            Text(day, style = MaterialTheme.typography.bodySmall, color = c.ink2)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            // Money in is green; money out stays in the text colour (a fee or a fine is not an error).
            Text(
                amountText,
                style = MaterialTheme.typography.titleSmall,
                color = if (tx.amountVnd > 0) c.ok else c.ink,
                textAlign = TextAlign.End,
            )
            Text(
                stringResource(R.string.wallet_tx_balance_after, after),
                style = MaterialTheme.typography.bodySmall,
                color = c.ink3,
                textAlign = TextAlign.End,
            )
        }
    }
}
