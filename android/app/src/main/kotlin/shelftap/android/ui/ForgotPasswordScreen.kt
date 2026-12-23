package shelftap.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.session.SessionManager
import shelftap.android.ui.theme.GateSize
import shelftap.android.ui.theme.LoginSize
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

/**
 * "Forgot password" from the login, in two steps: the email (a code is mailed when it belongs to a member; the answer is the same either way,
 * so the screen never says whether the email has an account), then the code with the new password typed twice. Nobody is signed in by it:
 * on success the screen hands the email back to the login. Nothing is saved: the code and passwords live in the screen's memory.
 */
class ForgotPasswordViewModel(private val session: SessionManager) : ViewModel() {
    enum class Step { EMAIL, RESET }

    data class UiState(
        val step: Step = Step.EMAIL,
        /** The address the code was asked for. */
        val email: String = "",
        val busy: Boolean = false,
        val error: UiText? = null,
        val resendIn: Int = 0,
        /** The password was changed: the screen leaves for the login. */
        val done: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val timer = ResendTimer(viewModelScope) { left -> _state.update { it.copy(resendIn = left) } }
    private var running: Job? = null

    /** Step 1, and "send again" on step 2. */
    fun sendCode(rawEmail: String) {
        val email = rawEmail.trim()
        if (!isEmailWellFormed(email)) return _state.update { it.copy(error = uiText(R.string.err_validation)) }
        op {
            try {
                val sent = session.requestRecoveryCode(email)
                timer.start(sent.resendAfter)
                _state.update { it.copy(step = Step.RESET, email = email, busy = false) }
            } catch (e: ApiException.Http) {
                if (e.code == ErrorCode.RATE_LIMITED && _state.value.step == Step.RESET) e.retryAfterSeconds?.let(timer::startAfter)
                throw e
            }
        }
    }

    /** Step 2: the code and the new password. A spent code (expired, or burned by the last wrong try) opens "send again". */
    fun resetPassword(rawCode: String, password: String, again: String) {
        val code = codeDigits(rawCode)
        if (code.length != CODE_LENGTH || !isPasswordLongEnough(password) || !passwordsMatch(password, again)) {
            return _state.update { it.copy(error = uiText(R.string.err_validation)) }
        }
        val email = _state.value.email
        op {
            session.completeRecovery(email, code, password)
            timer.stop()
            _state.update { it.copy(done = true, busy = false) }
        }
    }

    /** Back to the email step (a wrong address); the code is dropped. */
    fun editEmail() {
        running?.cancel()
        timer.stop()
        _state.update { UiState(email = it.email) }
    }

    /** Cancel: everything is discarded, including a call still on its way. */
    fun cancel() {
        running?.cancel()
        timer.stop()
        _state.value = UiState()
    }

    private fun op(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        running = viewModelScope.launch {
            try {
                block()
                _state.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val spent = registerFailure(e) is RegisterFailure.ResendCode
                if (spent) timer.stop()
                _state.update { it.copy(busy = false, error = if (spent) uiText(R.string.err_code_expired) else e.userMessage()) }
            }
        }
    }
}

private const val STEP_CHIP_FILL_FORGOT = 0.7f

/** The forgot-password screen. [onBack] leaves and discards; [onDone] gets the email once the password is changed. */
@Composable
fun ForgotPasswordScreen(initialEmail: String, onBack: () -> Unit, onDone: (String) -> Unit) {
    val vm = appViewModel { ForgotPasswordViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val cancel = { vm.cancel(); onBack() }
    BackHandler(onBack = cancel)
    LaunchedEffect(state.done) { if (state.done) { val email = state.email; vm.cancel(); onDone(email) } }
    ForgotPasswordContent(initialEmail, state, onSendCode = vm::sendCode, onReset = vm::resetPassword, onEditEmail = vm::editEmail, onCancel = cancel)
}

@Composable
internal fun ForgotPasswordContent(
    initialEmail: String, state: ForgotPasswordViewModel.UiState, onSendCode: (String) -> Unit, onReset: (String, String, String) -> Unit,
    onEditEmail: () -> Unit, onCancel: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    var email by rememberSaveable(state.email) { mutableStateOf(state.email.ifEmpty { initialEmail }) }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    LaunchedEffect(state.step) { code = ""; password = ""; again = "" }
    val reset = state.step == ForgotPasswordViewModel.Step.RESET
    val glass = rememberGateGlass()
    Box(Modifier.fillMaxSize()) {
        SoftBackdrop(Modifier.fillMaxWidth().height(GateSize.backdrop).then(if (glass != null) Modifier.recordBackdrop(glass) else Modifier))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding(vertical = BelowBand)).padding(horizontal = Spacing.l)) {
            Column(Modifier.padding(horizontal = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                Text(
                    stringResource(R.string.forgot_step, if (reset) 2 else 1), style = MaterialTheme.typography.labelMedium, color = c.ink2,
                    modifier = Modifier.clip(CircleShape).background(c.glass.copy(alpha = STEP_CHIP_FILL_FORGOT)).padding(horizontal = Spacing.m, vertical = Spacing.xs + Spacing.xs / 2),
                )
                Text(stringResource(R.string.forgot_title), style = ShelfTapText.detailTitle)
                Text(
                    if (reset) stringResource(R.string.forgot_code_body, state.email) else stringResource(R.string.forgot_email_body),
                    style = MaterialTheme.typography.bodyMedium, color = c.ink2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Spacer(Modifier.height(Spacing.xl + Spacing.m))
            GateCard(backdrop = glass) {
                if (!reset) {
                    LabeledField(stringResource(R.string.login_email), email, { email = it }, keyboardType = KeyboardType.Email, enabled = !state.busy, autofill = ContentType.EmailAddress)
                    ErrorText(state.error)
                    if (isEmailWellFormed(email)) {
                        PillAction(
                            stringResource(if (state.busy) R.string.register_sending else R.string.forgot_send), onClick = { onSendCode(email) },
                            container = c.primary, ink = c.onPrimary, enabled = !state.busy, height = LoginSize.button,
                        )
                    }
                } else {
                    LabeledField(
                        stringResource(R.string.code_label), code, { code = codeDigits(it) }, keyboardType = KeyboardType.Number, enabled = !state.busy,
                        placeholder = stringResource(R.string.code_hint), autofill = ContentType.SmsOtpCode,
                    )
                    LabeledField(stringResource(R.string.pw_new), password, { password = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_new_hint))
                    LabeledField(stringResource(R.string.pw_again), again, { again = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_again_hint))
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        RuleRow(stringResource(R.string.pw_rule_length, MIN_PASSWORD), isPasswordLongEnough(password))
                        RuleRow(stringResource(R.string.pw_rule_same), passwordsMatch(password, again))
                    }
                    ErrorText(state.error)
                    PillAction(
                        stringResource(if (state.busy) R.string.forgot_resetting else R.string.forgot_reset), onClick = { onReset(code, password, again) },
                        container = c.primary, ink = c.onPrimary,
                        enabled = !state.busy && code.length == CODE_LENGTH && isPasswordLongEnough(password) && passwordsMatch(password, again), height = LoginSize.button,
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ResendAction(state.resendIn, enabled = !state.busy, onResend = { onSendCode(state.email) }) }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(stringResource(R.string.register_change_email), onClick = onEditEmail) }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(stringResource(R.string.action_cancel), onClick = onCancel, ink = c.ink2) }
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}
