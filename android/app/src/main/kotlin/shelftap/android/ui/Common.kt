package shelftap.android.ui

import android.content.Intent
import android.nfc.Tag
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import shelftap.android.AppContainer
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.nfc.CardException
import shelftap.android.nfc.CccdException
import shelftap.android.nfc.NfcAvailability
import shelftap.android.nfc.TagReader
import shelftap.android.security.IntegrityFlag
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

val LocalContainer = compositionLocalOf<AppContainer> { error("AppContainer not provided") }

/** ViewModel built from the app container; [key] separates instances that differ by an argument. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = LocalContainer.current
    return viewModel(key = key, factory = viewModelFactory { initializer { create(container) } })
}

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(val message: UiText, val offline: Boolean = false) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/** What the member sees for a failure. Branches on the error `code`, never on the server's text. */
fun Throwable.userMessage(): UiText = when (this) {
    is ApiException.Http -> when (code) {
        ErrorCode.VALIDATION_FAILED -> uiText(R.string.err_validation)
        ErrorCode.PASSWORD_TOO_WEAK -> uiText(R.string.err_password_weak)
        ErrorCode.INVALID_CREDENTIALS -> uiText(R.string.err_invalid_credentials)
        ErrorCode.ACCOUNT_LOCKED -> uiText(R.string.err_account_locked)
        ErrorCode.TOKEN_INVALID -> uiText(R.string.err_token_invalid)
        ErrorCode.TOKEN_REUSED -> uiText(R.string.err_token_reused)
        ErrorCode.PASSWORD_CHANGE_REQUIRED -> uiText(R.string.err_password_change_required)
        ErrorCode.FORBIDDEN -> uiText(R.string.err_forbidden)
        ErrorCode.NOT_FOUND -> uiText(R.string.err_not_found)
        ErrorCode.CARD_NOT_ACTIVE -> uiText(R.string.err_card_not_active)
        ErrorCode.CARD_AUTH_FAILED -> uiText(R.string.err_card_auth_failed)
        ErrorCode.DEVICE_NOT_TRUSTED -> uiText(R.string.err_device_not_trusted)
        ErrorCode.CCCD_AUTH_FAILED -> uiText(R.string.err_cccd_auth_failed)
        ErrorCode.CCCD_NOT_REGISTERED -> uiText(R.string.err_cccd_not_registered)
        ErrorCode.CHALLENGE_EXPIRED -> uiText(R.string.err_challenge_expired)
        ErrorCode.COPY_NOT_AVAILABLE -> uiText(R.string.err_copy_not_available)
        ErrorCode.ALREADY_BORROWED_BY_YOU -> uiText(R.string.err_already_yours)
        ErrorCode.LOAN_LIMIT_REACHED -> uiText(R.string.err_loan_limit)
        ErrorCode.UNPAID_FINE -> uiText(R.string.err_unpaid_fine)
        ErrorCode.OVERDUE_LOAN -> uiText(R.string.err_overdue_loan)
        ErrorCode.RENEWAL_NOT_ALLOWED -> uiText(R.string.err_renewal_not_allowed)
        ErrorCode.RESERVED_BY_OTHER -> uiText(R.string.err_reserved_by_other)
        ErrorCode.ALREADY_RESERVED -> uiText(R.string.err_already_reserved)
        ErrorCode.COPY_AVAILABLE -> uiText(R.string.err_copy_available)
        ErrorCode.HOLD_LIMIT_REACHED -> uiText(R.string.err_hold_limit)
        ErrorCode.ACCOUNT_HAS_OPEN_ITEMS -> uiText(R.string.err_open_items)
        ErrorCode.MEMBERSHIP_FEE_DUE -> uiText(R.string.err_membership_fee_due)
        ErrorCode.INSUFFICIENT_BALANCE -> uiText(R.string.err_insufficient_balance)
        ErrorCode.CONFLICT -> uiText(R.string.err_conflict)
        ErrorCode.RATE_LIMITED -> retryAfterSeconds?.let { uiText(R.string.err_rate_limited_retry, it) } ?: uiText(R.string.err_rate_limited)
        ErrorCode.STEP_UP_REQUIRED -> uiText(R.string.err_step_up)
        ErrorCode.CODE_INVALID -> when (attemptsLeft) {
            null -> uiText(R.string.err_code_invalid)
            0 -> uiText(R.string.err_code_expired) // the last wrong try burned the code
            else -> uiText(R.string.err_code_invalid_left, attemptsLeft)
        }
        ErrorCode.CODE_EXPIRED -> uiText(R.string.err_code_expired)
        ErrorCode.REGISTRATION_EXPIRED -> uiText(R.string.err_registration_expired)
        ErrorCode.RECOVERY_INVALID -> uiText(R.string.err_recovery_invalid)
        ErrorCode.PASSWORD_CHANGE_TOO_SOON -> nextAllowedAt?.let { uiText(R.string.err_password_too_soon, formatDay(it)) } ?: uiText(R.string.err_password_too_soon_nodate)
        ErrorCode.IDENTITY_NOT_VERIFIED -> uiText(R.string.err_identity_not_verified)
        ErrorCode.MAIL_UNAVAILABLE -> uiText(R.string.err_mail_unavailable)
        ErrorCode.KEY_ALREADY_REGISTERED, ErrorCode.UNKNOWN -> uiText(R.string.err_server, status) // key registration is staff-only
    }
    is ApiException.Network -> uiText(R.string.err_network)
    is CardException.Lost -> uiText(R.string.err_card_lost)
    is CardException.Status -> if (sw == 0x6986) uiText(R.string.err_card_refused) else uiText(R.string.err_card_status, sw)
    is CardException.Protocol -> uiText(R.string.err_card_protocol)
    is CccdException.NoPace -> uiText(R.string.err_cccd_no_pace)
    is CccdException.WrongCan -> uiText(R.string.err_cccd_wrong_can)
    is CccdException.NoActiveAuth -> uiText(R.string.err_cccd_no_aa)
    is CccdException.Lost -> uiText(R.string.err_card_lost)
    else -> uiText(R.string.err_generic)
}

fun formatDate(iso: String): String =
    try {
        Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    } catch (_: DateTimeParseException) {
        iso
    }

fun formatLocalDate(date: String): String =
    try {
        LocalDate.parse(date).format(LOCAL_DAY_FORMAT)
    } catch (_: DateTimeParseException) {
        date
    }

private val LOCAL_DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

@Composable
fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(Spacing.xl), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun Spinner() = Centered { CircularProgressIndicator() }

@Composable
fun ErrorText(message: UiText?, modifier: Modifier = Modifier) {
    if (message != null) Text(message.asString(), color = MaterialTheme.colorScheme.error, modifier = modifier)
}

/** A failed [Load] for [Throwable]: no connection is flagged, so the screen can say so. */
fun Throwable.toFailed(): Load.Failed = Load.Failed(userMessage(), offline = this is ApiException.Network)

/** Loading / failed / content for a [Load]. [loading] is what shows while waiting: a skeleton for lists, a spinner by default. */
@Composable
fun <T> LoadView(load: Load<T>, onRetry: () -> Unit, loading: @Composable () -> Unit = { Spinner() }, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> loading()
        is Load.Failed -> ErrorState(load.message, load.offline, onRetry)
        is Load.Ready -> content(load.value)
    }
}

/**
 * The one fetch of a screen's view model at a time. [restart] is a load from scratch (the first load, the retry button): it cancels a
 * running fetch. [again] asks the server again for a screen that already shows its data, when the member pulls the list down
 * ([pulled]: the indicator turns while it runs) or quietly when the screen comes back into view; while a fetch runs it starts no
 * second one, and a pull then only shows the indicator until that fetch ends. View models are kept for the whole session, and loans,
 * reservations and money also change at the desk and the kiosk, so a screen that never asked again would show stale data.
 */
class Fetches(private val scope: CoroutineScope) {
    private val _pulling = MutableStateFlow(false)
    val pulling: StateFlow<Boolean> = _pulling.asStateFlow()
    @Volatile private var job: Job? = null

    val running: Boolean get() = job?.isActive == true

    fun restart(block: suspend CoroutineScope.() -> Unit) {
        job?.cancel()
        launchTracked(block)
    }

    fun again(pulled: Boolean, block: suspend CoroutineScope.() -> Unit) {
        if (pulled) _pulling.value = true
        if (running) return
        launchTracked(block)
    }

    // coroutineScope: the fetch ends when everything it launched has ended (a screen asks for loans, fines and balance at once), so
    // [running] and the indicator stay on until the last answer, not until the launches were made.
    private fun launchTracked(block: suspend CoroutineScope.() -> Unit) {
        // Assign job before start so a fast completion or cancellation cannot race with the finally check.
        val created = scope.launch(start = CoroutineStart.LAZY) {
            try {
                coroutineScope(block)
            } finally {
                if (job == null || job === coroutineContext[Job]) _pulling.value = false
            }
        }
        job = created
        created.start()
    }
}

/**
 * Pull the list down to ask the server again ([Fetches.again]); the content must scroll (a LazyColumn, a verticalScroll) for the pull
 * to reach it. Pages run under the glass top bar, so the indicator comes down below the bar ([LocalPageInsets]) and below
 * [indicatorTop] more (a search field that floats over the list), not hidden behind them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefreshBox(
    refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier.fillMaxSize(), indicatorTop: Dp = Spacing.none,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    val c = MaterialTheme.shelfTap
    val top = LocalPageInsets.current.top + indicatorTop
    // An answer often comes back in well under 100 ms: the indicator would vanish before the member saw it turn, and the pull would
    // feel as if nothing happened. After a pull it turns for at least MIN_REFRESH_SPIN_MS, and longer while the request still runs.
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(holding) {
        if (holding) {
            delay(MIN_REFRESH_SPIN_MS)
            holding = false
        }
    }
    val spinning = refreshing || holding
    PullToRefreshBox(
        isRefreshing = spinning,
        onRefresh = {
            holding = true
            onRefresh()
        },
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = spinning, modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
                containerColor = c.surface, color = c.primary,
            )
        },
        content = content,
    )
}

/** The least time the pull-to-refresh indicator turns after a pull, so the member sees that the pull did something. */
const val MIN_REFRESH_SPIN_MS = 1_000L

/** Warns, never blocks: the server is told the same flags in `X-Device-Integrity`. */
@Composable
fun IntegrityBanner(modifier: Modifier = Modifier) {
    val integrity = LocalContainer.current.integrity
    val flags by produceState(emptySet<IntegrityFlag>()) { value = withContext(Dispatchers.Default) { integrity.flags() } }
    if (flags.isNotEmpty()) {
        Text(
            stringResource(R.string.integrity_warning, flags.joinToString(", ") { it.wire }),
            color = MaterialTheme.colorScheme.error,
            modifier = modifier.fillMaxWidth(),
        )
    }
}

/** Reader mode while this screen is resumed; released on pause, so the system never sees a stale foreground reader. */
@Composable
fun NfcReaderEffect(flags: Int, onTag: (Tag) -> Unit) {
    val activity = LocalActivity.current ?: return
    val current by rememberUpdatedState(onTag)
    LifecycleResumeEffect(flags) {
        TagReader.enable(activity, flags) { current(it) }
        onPauseOrDispose { TagReader.disable(activity) }
    }
}

/**
 * Shows [content] when NFC is on; otherwise says what is missing. Re-checks on resume (the user may come back from settings).
 * [leave] is a way out that the screen offers under the message (the card login: back to the password), since the content that
 * held it is not shown when there is no NFC.
 */
@Composable
fun NfcGate(leave: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var availability by remember { mutableStateOf(TagReader.availability(context)) }
    LifecycleResumeEffect(Unit) {
        availability = TagReader.availability(context)
        onPauseOrDispose { }
    }
    when (availability) {
        NfcAvailability.READY -> content()
        NfcAvailability.MISSING -> Centered {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.nfc_missing))
                leave?.invoke()
            }
        }
        NfcAvailability.DISABLED -> Centered {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.nfc_off))
                PrimaryButton(onClick = { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) { Text(stringResource(R.string.nfc_open_settings)) }
                leave?.invoke()
            }
        }
    }
}
