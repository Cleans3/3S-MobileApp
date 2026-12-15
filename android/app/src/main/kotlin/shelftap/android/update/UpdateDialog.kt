package shelftap.android.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import shelftap.android.R
import shelftap.android.ui.PrimaryButton
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

/**
 * In-app update dialog. Uses [SecureFlagPolicy.SecureOn] to match the activity window's `FLAG_SECURE`,
 * and cannot be dismissed when [UpdateInfo.forced] is true.
 */
@Composable
fun UpdateDialog(
    state: UpdateUiState,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val info = state.available ?: return
    if (!state.promptVisible) return
    val forced = info.forced
    val busy = state.phase is UpdatePhase.Downloading || state.phase is UpdatePhase.Installing

    AlertDialog(
        onDismissRequest = { if (!forced && !busy) onLater() },
        properties = DialogProperties(
            dismissOnBackPress = !forced && !busy,
            dismissOnClickOutside = !forced && !busy,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        title = { Text(stringResource(R.string.update_available_title, info.versionName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                if (forced) {
                    Text(stringResource(R.string.update_forced_body), style = MaterialTheme.typography.bodyMedium)
                }
                when (val phase = state.phase) {
                    UpdatePhase.Idle -> {
                        if (!forced) {
                            Text(stringResource(R.string.update_available_body, info.versionName), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is UpdatePhase.Downloading -> {
                        val fraction = if (phase.totalBytes > 0L) {
                            (phase.downloadedBytes.toFloat() / phase.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        Text(
                            if (fraction != null) {
                                stringResource(R.string.update_downloading_pct, (fraction * 100).toInt())
                            } else {
                                stringResource(R.string.update_downloading)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (fraction != null) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    UpdatePhase.Installing -> {
                        Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is UpdatePhase.NeedsInstallPermission -> {
                        Text(stringResource(R.string.update_permission_body), style = MaterialTheme.typography.bodyMedium)
                    }
                    is UpdatePhase.Error -> {
                        val msg = when (phase.kind) {
                            UpdateError.SHA_MISMATCH -> R.string.update_err_sha
                            UpdateError.DOWNLOAD_FAILED -> R.string.update_err_download
                            UpdateError.INSTALL_CANCELLED -> R.string.update_err_cancelled
                            UpdateError.INSTALL_FAILED -> R.string.update_err_install
                        }
                        Text(stringResource(msg), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.danger)
                    }
                }
            }
        },
        confirmButton = {
            when (state.phase) {
                is UpdatePhase.NeedsInstallPermission -> {
                    PrimaryButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.update_open_settings))
                    }
                }
                is UpdatePhase.Downloading, UpdatePhase.Installing -> {
                    PrimaryButton(onClick = {}, enabled = false) {
                        Text(stringResource(R.string.update_action))
                    }
                }
                is UpdatePhase.Error -> {
                    PrimaryButton(onClick = onUpdate) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
                UpdatePhase.Idle -> {
                    PrimaryButton(onClick = onUpdate) {
                        Text(stringResource(R.string.update_action))
                    }
                }
            }
        },
        dismissButton = if (!forced) {
            {
                TextButton(onClick = onLater) {
                    Text(stringResource(R.string.update_later))
                }
            }
        } else {
            null
        },
    )
}
