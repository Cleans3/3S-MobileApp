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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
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
import shelftap.android.api.ErrorCode
import shelftap.android.api.Topup
import shelftap.android.api.TopupStatus
import shelftap.android.api.Wallet
import shelftap.android.api.WalletTx
import shelftap.android.api.WalletTxKind
import shelftap.android.data.Repository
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
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pollJob: Job? = null
    private var visible = false

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(wallet = Load.Loading) }
        viewModelScope.launch {
            val loaded = try { Load.Ready(repo.wallet()) } catch (e: ApiException) { e.toFailed() }
            _state.update { it.copy(wallet = loaded) }
        }
    }

    fun onAmountChange(raw: String) {
        val digitsOnly = raw.filter { it.isDigit() }
        _state.update { it.copy(amountInput = digitsOnly, amountError = null) }
    }

    fun selectPreset(amountVnd: Long) {
        _state.update { it.copy(amountInput = amountVnd.toString(), amountError = null) }
    }

    fun createTopup() = createTopup(afterStepUp = false)

    private fun createTopup(afterStepUp: Boolean) {
        if (_state.value.creatingTopup) return
        val amount = _state.value.amountInput.trim().toLongOrNull()
        if (amount == null || amount !in MIN_TOPUP_VND..MAX_TOPUP_VND) {
            _state.update { it.copy(amountError = uiText(R.string.wallet_topup_invalid_amount)) }
            return
        }
        stopPolling()
        _state.update { it.copy(creatingTopup = true, amountError = null, topupError = null) }
        viewModelScope.launch {
            try {
                val created = repo.createTopup(amount)
                _state.update { it.copy(creatingTopup = false, topup = created, topupError = null) }
                if (created.status == TopupStatus.PENDING && visible) {
                    startPolling(created.topupId)
                } else if (created.status == TopupStatus.PAID) {
                    refreshWalletQuietly()
                }
            } catch (e: ApiException) {
                if (!afterStepUp && e is ApiException.Http && e.code == ErrorCode.STEP_UP_REQUIRED) {
                    _state.update { it.copy(creatingTopup = false, needsPassword = true) }
                } else {
                    _state.update { it.copy(creatingTopup = false, topupError = e.userMessage()) }
                }
            }
        }
    }

    /** The password login worked: the top-up the card session was refused runs again, once. */
    fun stepUpDone() {
        _state.update { it.copy(needsPassword = false) }
        createTopup(afterStepUp = true)
    }

    fun stepUpDismissed() {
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
            _state.update { it.copy(wallet = Load.Ready(fresh)) }
        } catch (_: ApiException) {
            // Keep prior wallet snapshot visible if the follow-up refresh hits a transient network issue.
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
        vm.setScreenVisible(true)
        onPauseOrDispose { vm.setScreenVisible(false) }
    }

    LoadView(state.wallet, onRetry = vm::load, loading = { SkeletonList(modifier = Modifier.fillMaxSize()) }) { wallet ->
        val c = MaterialTheme.shelfTap
        LazyColumn(
            Modifier.fillMaxSize(),
            state = rememberPreparedListState(),
            contentPadding = pagePadding(GlassSize.page, Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                    StatTile(
                        stringResource(R.string.wallet_balance_label),
                        formatVnd(wallet.balanceVnd),
                        Modifier.weight(1f),
                    )
                    StatTile(
                        stringResource(R.string.wallet_fee_label),
                        formatVnd(wallet.annualFeeVnd),
                        Modifier.weight(1f),
                    )
                }
            }
            item {
                Text(
                    stringResource(R.string.wallet_fee_until, formatLocalDate(wallet.feePaidUntil)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.ink2,
                )
            }
            item {
                TopupSection(
                    state = state,
                    onAmountChange = vm::onAmountChange,
                    onSelectPreset = vm::selectPreset,
                    onCreate = vm::createTopup,
                    onDismiss = vm::dismissTopup,
                )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopupSection(
    state: WalletViewModel.UiState,
    onAmountChange: (String) -> Unit,
    onSelectPreset: (Long) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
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
            PillAction(
                label = stringResource(if (state.creatingTopup) R.string.wallet_topup_creating else R.string.wallet_topup_create),
                onClick = onCreate,
                container = c.primary,
                ink = c.onPrimary,
                enabled = !state.creatingTopup,
            )
        } else {
            TopupActiveCard(topup = topup, error = state.topupError, onNewTopup = onDismiss)
        }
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
            TopupStatus.PAID -> stringResource(R.string.wallet_topup_paid, formatVnd(topup.amountVnd)) to c.ok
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
                label = stringResource(R.string.wallet_topup_new),
                onClick = onNewTopup,
                container = if (topup.status == TopupStatus.PAID) okFill else c.primary,
                ink = if (topup.status == TopupStatus.PAID) Color.White else c.onPrimary,
            )
        }
    }
}

@Composable
private fun WalletTxRow(tx: WalletTx) {
    val c = MaterialTheme.shelfTap
    val label = stringResource(
        when (tx.kind) {
            WalletTxKind.TOPUP_QR -> R.string.wallet_tx_topup_qr
            WalletTxKind.TOPUP_CASH -> R.string.wallet_tx_topup_cash
            WalletTxKind.ANNUAL_FEE -> R.string.wallet_tx_annual_fee
            WalletTxKind.FINE_PAYMENT -> R.string.wallet_tx_fine_payment
        },
    )
    val positive = tx.amountVnd >= 0
    val amountText = (if (positive) "+" else "-") + formatVnd(kotlin.math.abs(tx.amountVnd))
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = AccountSize.rowTall)
            .clip(RoundedCornerShape(Radius.card))
            .background(c.glass.copy(alpha = CARD_FILL))
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(formatDay(tx.at), style = MaterialTheme.typography.bodySmall, color = c.ink2)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
            Text(
                amountText,
                style = MaterialTheme.typography.titleSmall,
                color = if (positive) c.ok else c.danger,
            )
            Text(
                stringResource(R.string.wallet_tx_balance_after, formatVnd(tx.balanceAfter)),
                style = MaterialTheme.typography.bodySmall,
                color = c.ink3,
            )
        }
    }
}
