package app.fuckchanger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
        Knob("Warna suara (besar ke kecil)", -8f..8f, steps, P.FORMANT),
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
        Knob("Geram", 0f..1f, percent, P.GROWL),
        Knob("Getar", 0f..3f, { "%.1f".format(it) }, P.VIBRATO),
        Knob("Serak", 0f..1f, percent, P.DRIVE),
        Knob("Ramai", 0f..1f, percent, P.CHORUS),
        Knob("Napas helm", 0f..1f, percent, P.HELMET),
        Knob("Jeda gema", 0f..900f, { "${it.roundToInt()} ms" }, P.ECHO_MS),
        Knob("Kuat gema", 0f..0.8f, percent, P.ECHO_MIX),
        Knob("Ruangan", 0f..1f, percent, P.REVERB),
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TuneSheet(m: AppModel, close: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    ModalBottomSheet(
        close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = Block,
        contentColor = LocalTones.current.text,
    ) {
        Column(Modifier.padding(horizontal = Side)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Racik ${m.voice?.name ?: "suara"}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ m.voice?.let(m::choose) }, enabled = m.tweaked) { Text("Ulangi dari awal") }
            }
            Text(status(m), color = LocalTones.current.muted, style = MaterialTheme.typography.bodySmall)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                NoiseSwitch(m)
                Sections.forEach { (title, knobs) ->
                    Text(
                        title,
                        Modifier.padding(top = 18.dp, bottom = 6.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    knobs.forEach { Dial(m, it) }
                }
            }
            SolidButton("Simpan sebagai suara baru") { naming = true }
            Spacer(Modifier.height(16.dp))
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
        Text(k.show(v), color = LocalTones.current.muted)
    }
    Slider(
        value = v.coerceIn(k.range),
        modifier = Modifier.semantics {
            contentDescription = k.name
            stateDescription = k.show(v)
        },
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
        shape = Block,
    )
}

/** Belongs to the room, not to the voice, so it stays when another voice is chosen. */
@Composable
private fun NoiseSwitch(m: AppModel) {
    val t = LocalTones.current
    Row(
        Modifier
            .fillMaxWidth()
            .focusRing()
            .toggleable(m.denoise, role = Role.Switch) { m.toggleDenoise() }
            .padding(vertical = 8.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Peredam bising", style = MaterialTheme.typography.titleMedium)
            Text("Membuang suara kipas dan ruangan", color = t.muted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            m.denoise, null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = t.onMark, checkedTrackColor = t.mark,
                uncheckedThumbColor = t.muted, uncheckedTrackColor = t.panel, uncheckedBorderColor = t.muted,
            ),
        )
    }
}
