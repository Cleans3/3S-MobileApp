package shelftap.android.ui.staff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.ui.AuthViewModel
import shelftap.android.ui.ErrorText
import shelftap.android.ui.LabeledField
import shelftap.android.ui.LocalContainer
import shelftap.android.ui.LocalPageInsets
import shelftap.android.ui.MIN_PASSWORD
import shelftap.android.ui.PillAction
import shelftap.android.ui.RuleRow
import shelftap.android.ui.TextAction
import shelftap.android.ui.appViewModel
import shelftap.android.ui.isPasswordChangeValid
import shelftap.android.ui.isPasswordLongEnough
import shelftap.android.ui.passwordsMatch
import shelftap.android.ui.theme.LoginSize
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

/** "Đăng nhập thủ thư": username and password. The password lives in memory only. */
@Composable
fun StaffLoginScreen(onBack: () -> Unit) {
    val vm = appViewModel { AuthViewModel(it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val c = MaterialTheme.shelfTap
    val insets = LocalPageInsets.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
            .padding(start = Spacing.xl, end = Spacing.xl, top = insets.top + Spacing.xl, bottom = insets.bottom + Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Text(stringResource(R.string.staff_login_title), style = ShelfTapText.detailTitle)
        LabeledField(stringResource(R.string.staff_username), username, { username = it }, enabled = !state.busy)
        LabeledField(stringResource(R.string.login_password), password, { password = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy)
        ErrorText(state.error, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        PillAction(
            stringResource(if (state.busy) R.string.login_busy else R.string.login_action), onClick = { vm.staffLogin(username, password) },
            container = c.primary, ink = c.onPrimary, enabled = !state.busy && username.isNotBlank() && password.isNotEmpty(), height = LoginSize.button,
            description = stringResource(R.string.staff_login_title),
        )
        TextAction(stringResource(R.string.staff_login_back), onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** The forced password change of a new staff account (no mailed code: the current password is the proof). */
@Composable
fun StaffPasswordScreen() {
    val vm = appViewModel { StaffPasswordViewModel(it.staff, it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val session = LocalContainer.current.session
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().imePadding().padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Text(stringResource(R.string.pw_forced_title), style = ShelfTapText.detailTitle)
        Text(stringResource(R.string.pw_forced_body), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        LabeledField(stringResource(R.string.pw_current_issued), current, { current = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy)
        LabeledField(stringResource(R.string.pw_new), new, { new = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_new_hint))
        LabeledField(stringResource(R.string.pw_again), again, { again = it }, keyboardType = KeyboardType.Password, password = true, enabled = !state.busy, placeholder = stringResource(R.string.pw_again_hint))
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            RuleRow(stringResource(R.string.pw_rule_length, MIN_PASSWORD), isPasswordLongEnough(new))
            RuleRow(stringResource(R.string.pw_rule_differs), new.isNotEmpty() && new != current)
            RuleRow(stringResource(R.string.pw_rule_same), passwordsMatch(new, again))
        }
        ErrorText(state.error)
        PillAction(
            stringResource(if (state.busy) R.string.pw_saving else R.string.pw_save), onClick = { vm.change(current, new) },
            container = c.primary, ink = c.onPrimary, enabled = !state.busy && isPasswordChangeValid(current, new, again), height = LoginSize.button,
        )
        TextAction(stringResource(R.string.action_logout), onClick = { scope.launch { session.logout() } }, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}
