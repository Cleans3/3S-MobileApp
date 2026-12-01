package shelftap.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import shelftap.android.api.SessionItem
import shelftap.android.data.Repository
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.dangerSolid
import shelftap.android.ui.theme.shelfTap

/**
 * The member's signed-in devices. Ending one needs a password login: on a card session the server answers STEP_UP_REQUIRED, the
 * password dialog opens, and the action runs again once it succeeds.
 */
class SessionsViewModel(private val repo: Repository) : ViewModel() {
    data class UiState(
        val items: Load<List<SessionItem>> = Load.Loading,
        val busy: Boolean = false,
        val error: UiText? = null,
        val needsPassword: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var retry: (() -> Unit)? = null

    init {
        load()
    }

    fun load() {
        _state.update { UiState() }
        viewModelScope.launch {
            _state.update { it.copy(items = try { Load.Ready(repo.sessions()) } catch (e: ApiException) { e.toFailed() }) }
        }
    }

    fun end(sessionId: String) = act { repo.endSession(sessionId) }

    fun endOthers() = act { repo.endOtherSessions() }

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
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
                retry = null
                val items = repo.sessions()
                _state.update { it.copy(busy = false, items = Load.Ready(items)) }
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

private const val ROW_FILL = 0.8f

/** What the confirmation sheet is about: one session (by id and name), or every other one. */
private sealed interface Pending {
    data class One(val id: String, val name: String) : Pending
    data object Others : Pending
}

@Composable
fun SessionsScreen() {
    val vm = appViewModel { SessionsViewModel(it.repository) }
    val state by vm.state.collectAsStateWithLifecycle()
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingName by rememberSaveable { mutableStateOf("") }
    var pendingAll by rememberSaveable { mutableStateOf(false) }
    val pending: Pending? = when {
        pendingAll -> Pending.Others
        pendingId != null -> Pending.One(pendingId!!, pendingName)
        else -> null
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.account_sessions), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = GlassSize.page, vertical = Spacing.l),
        )
        ErrorText(state.error, Modifier.padding(horizontal = GlassSize.page))
        LoadView(state.items, onRetry = vm::load, loading = { SkeletonList(modifier = Modifier.fillMaxSize()) }) { items ->
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = pagePadding(GlassSize.page, Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                items(items, key = { it.sessionId }) { s ->
                    val name = s.deviceName ?: stringResource(R.string.sessions_unnamed)
                    SessionRow(s, name, busy = state.busy, onEnd = { pendingId = s.sessionId; pendingName = name })
                }
                item {
                    if (items.size > 1) {
                        PillAction(
                            stringResource(R.string.sessions_end_others), onClick = { pendingAll = true },
                            container = dangerSolid, ink = Color.White, enabled = !state.busy,
                        )
                    } else {
                        Text(stringResource(R.string.sessions_only_this), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.ink2)
                    }
                }
            }
        }
    }

    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pendingId = null; pendingAll = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Text(
                    when (pending) {
                        is Pending.One -> stringResource(R.string.sessions_confirm_one, pending.name)
                        Pending.Others -> stringResource(R.string.sessions_confirm_all)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    when (pending) {
                        is Pending.One -> vm.end(pending.id)
                        Pending.Others -> vm.endOthers()
                    }
                    pendingId = null
                    pendingAll = false
                }) { Text(stringResource(R.string.sessions_end)) }
            },
            dismissButton = { TextButton(onClick = { pendingId = null; pendingAll = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (state.needsPassword) StepUpDialog(onDismiss = vm::stepUpDismissed, onDone = vm::stepUpDone)
}

@Composable
private fun SessionRow(s: SessionItem, name: String, busy: Boolean, onEnd: () -> Unit) {
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(c.glass.copy(alpha = ROW_FILL))
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
            if (s.current) {
                Text(
                    stringResource(R.string.sessions_this_device), style = MaterialTheme.typography.labelSmall, color = c.onPrimary,
                    modifier = Modifier.clip(CircleShape).background(c.primary).padding(horizontal = Spacing.s, vertical = Spacing.xs),
                )
            }
        }
        Text(
            stringResource(if (s.method == "CARD") R.string.sessions_method_card else R.string.sessions_method_pwd),
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        Text(
            stringResource(R.string.sessions_dates, formatDay(s.createdAt), formatDay(s.lastUsedAt)),
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        if (!s.current) {
            PillAction(
                stringResource(R.string.sessions_end), onClick = onEnd, container = c.surface, ink = c.ink, enabled = !busy,
                description = stringResource(R.string.sessions_end_for, name),
            )
        }
    }
}
