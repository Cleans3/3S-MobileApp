package shelftap.android.probe

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import shelftap.android.nfc.TagReader
import shelftap.android.ui.NfcReaderEffect

/** Its own launcher entry, "CCCD probe": a field test of reading the CCCD chip. Nothing is logged, stored or sent. */
class CccdProbeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { ProbeScreen() } } }
    }
}

@Composable
private fun ProbeScreen() {
    var can by remember { mutableStateOf("") }
    var docNo by remember { mutableStateOf("") }
    var dob by remember { mutableStateOf("") }
    var exp by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<ProbeLine>>(emptyList()) }
    val scope = rememberCoroutineScope()

    val access: ChipAccess? = when {
        can.length == 6 -> ChipAccess.Can(can)
        docNo.isNotBlank() && dob.length == 6 && exp.length == 6 -> ChipAccess.Mrz(docNo, dob, exp)
        else -> null
    }
    // Reader mode stays on for the whole screen: turning it off while busy would drop the card mid-read ("Not connected").
    NfcReaderEffect(TagReader.CARD_FLAGS) { tag ->
        val chosen = access
        if (chosen != null && !busy) {
            val isoDep = TagReader.isoDep(tag) ?: return@NfcReaderEffect
            busy = true
            scope.launch {
                lines = withContext(Dispatchers.IO) { CccdProbe.run(isoDep, chosen) }
                busy = false
            }
        }
    }

    Column(
        Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("CCCD probe", style = MaterialTheme.typography.headlineSmall)
        Text("PACE: CAN = last 6 digits of the CCCD number. Or BAC: MRZ document number + dates as YYMMDD.")
        OutlinedTextField(can, { can = it.filter(Char::isDigit).take(6) }, label = { Text("CAN (6 digits)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        OutlinedTextField(docNo, { docNo = it.uppercase().take(9) }, label = { Text("MRZ document number (BAC)") })
        OutlinedTextField(dob, { dob = it.filter(Char::isDigit).take(6) }, label = { Text("Date of birth YYMMDD (BAC)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(exp, { exp = it.filter(Char::isDigit).take(6) }, label = { Text("Date of expiry YYMMDD (BAC)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Text(when {
            busy -> "Reading… keep the card on the phone"
            access == null -> "Fill the CAN, or the three MRZ fields"
            else -> "Hold the CCCD against the back of the phone"
        }, style = MaterialTheme.typography.titleMedium)
        for (l in lines) {
            val mark = when (l.ok) { true -> "✔ "; false -> "✘ "; null -> "" }
            val color = when (l.ok) { true -> Color(0xFF2E7D32); false -> Color(0xFFC62828); null -> Color.Unspecified }
            Text("$mark${l.label}: ${l.value}", color = color)
        }
    }
}
