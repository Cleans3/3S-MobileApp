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
 * Self-registration in three steps: email, the 6-digit code mailed to it, then name and password. The account exists only after the last
 * step succeeds; leaving at any step creates nothing. The registration token proves the email and lives in this model's memory only: not in
 * the saved state of the screen, not on disk, and [reset] drops it.
 */
class RegisterViewModel(private val session: SessionManager) : ViewModel() {
    enum class Step { EMAIL, CODE, PASSWORD }

    data class UiState(
        val step: Step = Step.EMAIL,
        /** The address the code was sent to (the field keeps what is typed). */
        val email: String = "",
        val busy: Boolean = false,
        val error: UiText? = null,
        /** Seconds until "send again" works. */
        val resendIn: Int = 0,
        /** The email already belongs to a member: the way on is the login. */
        val emailTaken: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val timer = ResendTimer(viewModelScope) { left -> _state.update { it.copy(resendIn = left) } }
    private var registrationToken: String? = null
    private var running: Job? = null

    /** Step 1, and "send again" on step 2. */
    fun sendCode(rawEmail: String) {
        val email = rawEmail.trim()
        if (!isEmailWellFormed(email)) return fail(uiText(R.string.err_validation))
        op {
            try {
                val sent = session.requestRegistrationCode(email)
                registrationToken = null
                timer.start(sent.resendAfter)
                _state.update { it.copy(step = Step.CODE, email = email, busy = false) }
            } catch (e: ApiException.Http) {
                if (e.code == ErrorCode.RATE_LIMITED && _state.value.step == Step.CODE) e.retryAfterSeconds?.let(timer::startAfter)
                throw e
            }
        }
    }

    /** Step 2: the code proves the email. A wrong code says how many tries are left; a spent one opens "send again". */
    fun verify(rawCode: String) {
        val code = codeDigits(rawCode)
        if (code.length != CODE_LENGTH) return fail(uiText(R.string.err_validation))
        val email = _state.value.email
        op {
            registrationToken = session.verifyRegistrationCode(email, code)
            timer.stop()
            _state.update { it.copy(step = Step.PASSWORD, busy = false) }
        }
    }

    /** Step 3: creates the account and signs in on this phone; the session state then leaves the sign-in screens. */
    fun complete(fullName: String, password: String, again: String) {
        val token = registrationToken ?: return onFailure(RegisterFailure.Restart(uiText(R.string.err_registration_expired)))
        if (!isRegisterFormValid(fullName, password, again)) return fail(uiText(R.string.err_validation))
        op {
            session.completeRegistration(token, fullName.trim(), password)
            registrationToken = null
        }
    }

    /** Back to the email step, dropping the code and the token (the member typed a wrong address). */
    fun editEmail() {
        running?.cancel()
        registrationToken = null
        timer.stop()
        _state.update { UiState(email = it.email) }
    }

    /** Cancel: everything is discarded, including a call still on its way. */
    fun reset() {
        running?.cancel()
        registrationToken = null
        timer.stop()
        _state.value = UiState()
    }

    private fun fail(message: UiText) = _state.update { it.copy(error = message) }

    private fun onFailure(f: RegisterFailure) {
        when (f) {
            is RegisterFailure.Show -> _state.update { it.copy(busy = false, error = f.message) }
            is RegisterFailure.ResendCode -> {
                timer.stop()
                _state.update { it.copy(busy = false, step = Step.CODE, error = f.message) }
            }
            is RegisterFailure.Restart -> {
                running?.cancel()
                registrationToken = null
                timer.stop()
                _state.value = UiState(error = f.message)
            }
            is RegisterFailure.EmailTaken -> {
                registrationToken = null
                _state.update { it.copy(busy = false, error = f.message, emailTaken = true) }
            }
        }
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
                onFailure(registerFailure(e))
            }
        }
    }
}

private const val STEP_CHIP_FILL = 0.7f

/** Create an account, from the welcome and login screens. [onBack] leaves (and discards); [onLogin] goes to the login. */
@Composable
fun RegisterScreen(onBack: () -> Unit, onLogin: () -> Unit) {
    val vm = appViewModel { RegisterViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val cancel = { vm.reset(); onBack() }
    BackHandler(onBack = cancel)
    RegisterContent(
        state, onSendCode = vm::sendCode, onVerify = vm::verify, onComplete = vm::complete, onEditEmail = vm::editEmail,
        onCancel = cancel, onLogin = { vm.reset(); onLogin() },
    )
}

@Composable
internal fun RegisterContent(
    state: RegisterViewModel.UiState, onSendCode: (String) -> Unit, onVerify: (String) -> Unit, onComplete: (String, String, String) -> Unit,
    onEditEmail: () -> Unit, onCancel: () -> Unit, onLogin: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    var email by rememberSaveable(state.email) { mutableStateOf(state.email) }
    var name by rememberSaveable { mutableStateOf("") }
    // The code and the passwords are never saved with the screen.
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    LaunchedEffect(state.step) {
        code = ""
        if (state.step != RegisterViewModel.Step.PASSWORD) { password = ""; again = "" }
    }
    val step = state.step
    val stepNumber = step.ordinal + 1
    val glass = rememberGateGlass()
    Box(Modifier.fillMaxSize()) {
        SoftBackdrop(Modifier.fillMaxWidth().height(GateSize.backdrop).then(if (glass != null) Modifier.recordBackdrop(glass) else Modifier))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding(vertical = BelowBand)).padding(horizontal = Spacing.l),
        ) {
            Column(Modifier.padding(horizontal = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m - Spacing.xs / 2)) {
                Text(
                    stringResource(R.string.register_step, stepNumber), style = MaterialTheme.typography.labelMedium, color = c.ink2,
                    modifier = Modifier.clip(CircleShape).background(c.glass.copy(alpha = STEP_CHIP_FILL)).padding(horizontal = Spacing.m, vertical = Spacing.xs + Spacing.xs / 2),
                )
                Text(stringResource(R.string.register_title), style = ShelfTapText.detailTitle)
                Text(
                    when (step) {
                        RegisterViewModel.Step.EMAIL -> stringResource(R.string.register_email_body)
                        RegisterViewModel.Step.CODE -> stringResource(R.string.register_code_body, state.email)
                        RegisterViewModel.Step.PASSWORD -> stringResource(R.string.register_password_body)
                    },
                    style = MaterialTheme.typography.bodyMedium, color = c.ink2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Spacer(Modifier.height(Spacing.xl + Spacing.m))
            GateCard(backdrop = glass) {
                when (step) {
                    RegisterViewModel.Step.EMAIL -> {
                        LabeledField(stringResource(R.string.login_email), email, { email = it }, keyboardType = KeyboardType.Email, enabled = !state.busy, autofill = ContentType.EmailAddress)
                        ErrorText(state.error)
                        // The button shows only for an address that can receive a code.
                        if (isEmailWellFormed(email)) {
                            PillAction(
                                stringResource(if (state.busy) R.string.register_sending else R.string.register_verify_email), onClick = { onSendCode(email) },
                                container = c.primary, ink = c.onPrimary, enabled = !state.busy, height = LoginSize.button,
                            )
                        }
                    }
                    RegisterViewModel.Step.CODE -> {
                        LabeledField(
                            stringResource(R.string.code_label), code, { code = codeDigits(it) }, keyboardType = KeyboardType.Number, enabled = !state.busy,
                            placeholder = stringResource(R.string.code_hint), autofill = ContentType.SmsOtpCode,
                        )
                        ErrorText(state.error)
                        PillAction(
                            stringResource(if (state.busy) R.string.register_checking else R.string.register_confirm_code), onClick = { onVerify(code) },
                            container = c.primary, ink = c.onPrimary, enabled = !state.busy && code.length == CODE_LENGTH, height = LoginSize.button,
                        )
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ResendAction(state.resendIn, enabled = !state.busy, onResend = { onSendCode(state.email) })
                        }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextAction(stringResource(R.string.register_change_email), onClick = onEditEmail)
                        }
                    }
                    RegisterViewModel.Step.PASSWORD -> {
                        LabeledField(stringResource(R.string.register_full_name), name, { name = it }, enabled = !state.busy, autofill = ContentType.PersonFullName)
                        LabeledField(stringResource(R.string.pw_new), password, { password = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_new_hint))
                        LabeledField(stringResource(R.string.pw_again), again, { again = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_again_hint))
                        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            RuleRow(stringResource(R.string.pw_rule_length, MIN_PASSWORD), isPasswordLongEnough(password))
                            RuleRow(stringResource(R.string.pw_rule_same), passwordsMatch(password, again))
                        }
                        ErrorText(state.error)
                        PillAction(
                            stringResource(if (state.busy) R.string.register_creating else R.string.register_create), onClick = { onComplete(name, password, again) },
                            container = c.primary, ink = c.onPrimary, enabled = !state.busy && isRegisterFormValid(name, password, again), height = LoginSize.button,
                        )
                    }
                }
                if (state.emailTaken) {
                    PillAction(stringResource(R.string.login_action), onClick = onLogin, container = c.glass, ink = c.ink, height = LoginSize.button)
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction(stringResource(R.string.action_cancel), onClick = onCancel, ink = c.ink2)
            }
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}
