package shelftap.android.ui.staff

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import shelftap.android.R
import shelftap.android.ui.Cover
import shelftap.android.ui.appViewModel
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.CoverSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.dangerSolid
import shelftap.android.ui.theme.okFill

private val VERDICT_ICON = 96.dp

/** Kiểm tra cửa ra: the whole page turns green or red. The icon and the words say it too. */
@Composable
fun ExitScreen() {
    val vm = appViewModel { ExitViewModel(it.staff) }
    val state by vm.state.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    var buzzed by remember { mutableIntStateOf(vm.taps) }
    LaunchedEffect(state) {
        if (state != ExitState.Idle && state != ExitState.Checking && vm.taps > buzzed) {
            buzzed = vm.taps
            val green = (state as? ExitState.Checked)?.check?.onLoan == true
            haptics.performHapticFeedback(if (green) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
            scroll.animateScrollTo(0) // the verdict is at the top
        }
    }
    val s = state
    val fill = when {
        s is ExitState.Checked && s.check.onLoan -> okFill
        s is ExitState.Checked || s == ExitState.Unknown || s == ExitState.NotABook -> dangerSolid
        else -> MaterialTheme.colorScheme.background
    }
    val ink = if (fill == okFill || fill == dangerSolid) Color.White else MaterialTheme.colorScheme.onBackground
    Column(
        Modifier.fillMaxSize().background(fill).verticalScroll(scroll).imePadding().padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.spacedBy(Spacing.m), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val word = when (s) {
                ExitState.Idle -> R.string.staff_exit_ready
                ExitState.Checking -> R.string.staff_exit_checking
                is ExitState.Checked -> if (s.check.onLoan) R.string.staff_exit_green else R.string.staff_exit_red
                ExitState.Unknown -> R.string.staff_exit_unknown
                ExitState.NotABook -> R.string.err_not_book_tag
                is ExitState.Failed -> R.string.staff_exit_failed
            }
            when (s) {
                ExitState.Idle -> Unit
                ExitState.Checking -> CircularProgressIndicator()
                is ExitState.Checked -> LucideIcon(if (s.check.onLoan) LucideIcons.Check else LucideIcons.X, tint = ink, size = VERDICT_ICON)
                else -> LucideIcon(LucideIcons.CircleAlert, tint = ink, size = VERDICT_ICON)
            }
            Text(stringResource(word), style = MaterialTheme.typography.headlineMedium, color = ink, textAlign = TextAlign.Center)
            if (s is ExitState.Failed) Text(s.message.asString(), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            if (s is ExitState.Checked) {
                Cover(s.check.coverUrl, s.check.title, Modifier.size(CoverSize.detailWidth, CoverSize.detailHeight), RoundedCornerShape(Radius.cover))
                Text(s.check.title, style = MaterialTheme.typography.titleLarge, color = ink, textAlign = TextAlign.Center)
                Text(stringResource(R.string.staff_barcode, s.check.barcode), style = MaterialTheme.typography.titleMedium, color = ink)
            }
        }
        // On its own page colour, so that its words and buttons read the same over green and red.
        Column(Modifier.clip(RoundedCornerShape(Radius.card)).background(MaterialTheme.colorScheme.background).padding(Spacing.l)) {
            ScanInput(R.string.staff_exit_hint, onCode = vm::scanned, onNotBook = vm::notABook)
        }
    }
}
