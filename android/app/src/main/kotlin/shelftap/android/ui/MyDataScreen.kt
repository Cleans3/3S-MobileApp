package shelftap.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.data.Repository
import shelftap.android.session.SessionManager
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.dangerSolid
import shelftap.android.ui.theme.shelfTap

/**
 * The member's rights over their data: download everything the library keeps, and erase the account. Both need a fresh password
 * login: on STEP_UP_REQUIRED the password dialog opens and the action runs again when it succeeds.
 */
class MyDataViewModel(private val repo: Repository, private val session: SessionManager) : ViewModel() {
    data class UiState(
        val busy: Boolean = false,
        val error: UiText? = null,
        val saved: Boolean = false,
        val needsPassword: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var retry: (() -> Unit)? = null

    /** Fetches the export and hands the bytes to [write] (which writes them where the member chose). */
    fun export(write: (ByteArray) -> Unit) = act {
        write(repo.exportMyData())
        _state.update { it.copy(saved = true) }
    }

    /** Erases the account; on success this device is signed out too. */
    fun erase(password: String) = act {
        repo.eraseAccount(password)
        session.accountErased()
    }

    fun stepUpDone() {
        _state.update { it.copy(needsPassword = false) }
        retry?.invoke()
    }

    fun stepUpDismissed() {
        retry = null
        _state.update { it.copy(needsPassword = false) }
    }

    private fun act(block: suspend () -> Unit) {
        retry = { act(block) }
        _state.update { it.copy(busy = true, error = null, saved = false) }
        viewModelScope.launch {
            try {
                block()
                retry = null
                _state.update { it.copy(busy = false) }
            } catch (e: ApiException) {
                if (e is ApiException.Http && e.code == ErrorCode.STEP_UP_REQUIRED) {
                    _state.update { it.copy(busy = false, needsPassword = true) }
                } else {
                    retry = null
                    _state.update { it.copy(busy = false, error = e.userMessage()) }
                }
            }
        }
    }
}

@Composable
fun MyDataScreen() {
    val vm = appViewModel { MyDataViewModel(it.repository, it.session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askErase by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            vm.export { bytes -> context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
        }
    }
    val c = MaterialTheme.shelfTap

    // The page's name is in the top bar; the page starts below the bar and ends above the screen's foot ([pagePadding]).
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding(GlassSize.page, BelowBand)),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(stringResource(R.string.mydata_notice), style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        ErrorText(state.error)
        if (state.saved) Text(stringResource(R.string.mydata_saved), style = MaterialTheme.typography.bodyMedium, color = c.ok)

        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(c.glass.copy(alpha = 0.8f)).padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.mydata_export_caption), style = MaterialTheme.typography.bodySmall, color = c.ink2)
            PillAction(stringResource(R.string.mydata_export), onClick = { saver.launch("shelftap-du-lieu.json") }, container = c.surface, ink = c.ink, enabled = !state.busy)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(c.glass.copy(alpha = 0.8f)).padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.mydata_erase_caption), style = MaterialTheme.typography.bodySmall, color = c.ink2)
            PillAction(stringResource(R.string.mydata_erase), onClick = { password = ""; askErase = true }, container = dangerSolid, ink = Color.White, enabled = !state.busy)
        }
    }

    if (askErase) {
        AlertDialog(
            onDismissRequest = { askErase = false; password = "" },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(stringResource(R.string.mydata_erase_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.mydata_erase_body))
                    PasswordField(password, { password = it }, stringResource(R.string.login_password), Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotEmpty() && !state.busy, onClick = { val p = password; askErase = false; password = ""; vm.erase(p) }) {
                    Text(stringResource(R.string.mydata_erase))
                }
            },
            dismissButton = { TextButton(onClick = { askErase = false; password = "" }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (state.needsPassword) StepUpDialog(onDismiss = vm::stepUpDismissed, onDone = vm::stepUpDone)
}
