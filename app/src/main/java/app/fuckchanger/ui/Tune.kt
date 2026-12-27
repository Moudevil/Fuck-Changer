package app.fuckchanger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.audio.P
import kotlin.math.roundToInt

private class Knob(
    val name: String,
    val range: ClosedFloatingPointRange<Float>,
    val show: (Float) -> String,
    vararg val index: Int,
)

private val percent = { v: Float -> "${(v * 100).roundToInt()}%" }
private val steps = { v: Float -> "%+.1f".format(v) }
private val decibel = { v: Float -> "%+.0f dB".format(v) }

private val Sections = listOf(
    "Suara" to listOf(
        Knob("Nada tujuan", 0f..350f, { if (it < 60f) "ikut nada asli" else "${it.roundToInt()} Hz" }, P.TARGET_HZ),
        Knob("Geser nada", -12f..12f, steps, P.PITCH),
        Knob("Warna suara (besar–kecil)", -8f..8f, steps, P.FORMANT),
        Knob("Intonasi", 0f..2f, percent, P.RANGE),
        Knob("Napas", 0f..1f, percent, P.BREATH),
    ),
    "Nada bunyi" to listOf(
        Knob("Bass", -12f..12f, decibel, P.EQ, P.EQ + 1),
        Knob("Tengah", -12f..12f, decibel, P.EQ + 3, P.EQ + 4),
        Knob("Treble", -12f..12f, decibel, P.EQ + 6, P.EQ + 7),
        Knob("Volume", -24f..24f, decibel, P.GAIN),
    ),
    "Efek" to listOf(
        Knob("Robot", 0f..300f, { if (it < 40f) "mati" else "${it.roundToInt()} Hz" }, P.ROBOT_HZ),
        Knob("Bisikan", 0f..1f, percent, P.WHISPER),
        Knob("Serak", 0f..1f, percent, P.DRIVE),
        Knob("Ramai", 0f..1f, percent, P.CHORUS),
        Knob("Jeda gema", 0f..900f, { "${it.roundToInt()} ms" }, P.ECHO_MS),
        Knob("Kuat gema", 0f..0.8f, percent, P.ECHO_MIX),
        Knob("Ruangan", 0f..1f, percent, P.REVERB),
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TuneSheet(m: AppModel, close: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Racik suara", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                Row {
                    TextButton({ m.voice?.let(m::choose) }, enabled = m.tweaked) { Text("Ulang") }
                    Button({ naming = true }) { Text("Simpan", fontWeight = FontWeight.Bold) }
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Sections.forEach { (title, knobs) ->
                    Text(
                        title,
                        Modifier.padding(top = 18.dp, bottom = 6.dp),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    knobs.forEach { Dial(m, it) }
                }
            }
        }
    }
    if (naming) NameDialog({ naming = false }) {
        naming = false
        m.saveVoice(it)
        close()
    }
}

@Composable
private fun Dial(m: AppModel, k: Knob) {
    val v = m.params[k.index[0]]
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(k.name)
        Text(k.show(v), color = Muted)
    }
    Slider(
        value = v.coerceIn(k.range),
        onValueChange = { x -> m.tweak { p -> k.index.forEach { p[it] = x } } },
        valueRange = k.range,
        onValueChangeFinished = { if (m.mode == Mode.RECORD && m.take != null && !m.recording) m.play() },
    )
}

@Composable
private fun NameDialog(cancel: () -> Unit, done: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Simpan suara baru") },
        text = { OutlinedTextField(name, { name = it.take(18) }, label = { Text("Nama") }, singleLine = true) },
        confirmButton = { TextButton({ done(name) }, enabled = name.isNotBlank()) { Text("Simpan") } },
        dismissButton = { TextButton(cancel) { Text("Batal") } },
    )
}
