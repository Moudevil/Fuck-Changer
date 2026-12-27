package app.fuckchanger.ui

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.P
import app.fuckchanger.mic.VirtualMicClient.Access
import kotlin.math.roundToInt

private val Ink = Color(0xFF17111F)
private val Panel = Color(0xFF251C31)
private val Line = Color(0xFF43364F)
private val Text = Color(0xFFF4ECF7)
private val Muted = Color(0xFFB9A9C4)
private val Coral = Color(0xFFFF6F91)
private val Mint = Color(0xFF7FE3C4)

private val Colors = darkColorScheme(
    primary = Coral, onPrimary = Ink,
    secondary = Mint, onSecondary = Ink,
    background = Ink, onBackground = Text,
    surface = Ink, onSurface = Text,
    surfaceVariant = Panel, onSurfaceVariant = Muted,
    outline = Line,
)

@Composable
fun App(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) {
    MaterialTheme(colorScheme = Colors) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(m.message) {
            m.message?.let {
                snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
                m.message = null
            }
        }
        Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
            Column(
                Modifier
                    .padding(pad)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ModeTabs(m.mode, m::switchTo)
                when (m.mode) {
                    Mode.RECORD -> RecordPane(m, withMic, open)
                    Mode.LIVE -> LivePane(m, withMic)
                    Mode.MIC -> MicPane(m)
                }
                Presets(m)
                Mixer(m)
            }
        }
    }
}

@Composable
private fun ModeTabs(current: Mode, pick: (Mode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(4.dp),
    ) {
        Mode.entries.forEach { mode ->
            val on = mode == current
            Text(
                mode.title,
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Text else Color.Transparent)
                    .selectable(on, role = Role.Tab) { pick(mode) }
                    .padding(vertical = 12.dp),
                color = if (on) Ink else Muted,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The one big control on each tab. Its ring follows the voice level. */
@Composable
private fun BigButton(label: String, active: Boolean, level: Float, enabled: Boolean = true, onClick: () -> Unit) {
    val ring by animateFloatAsState(if (active) level.coerceIn(0f, 1f) else 0f, label = "level")
    val fill by animateColorAsState(if (active) Mint else if (enabled) Coral else Line, label = "fill")
    Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(140.dp)
                .drawBehind { drawCircle(fill.copy(alpha = 0.25f), size.minDimension / 2 * (1f + 0.5f * ring)) }
                .clip(CircleShape)
                .background(fill)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = Ink,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    Modifier.fillMaxWidth(),
    color = Muted,
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
)

@Composable
private fun RecordPane(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(if (m.recording) "Selesai" else "Rekam", m.recording, m.level) { withMic(m::toggleRecording) }
        val take = m.take
        if (take == null || m.recording) {
            Note(if (m.recording) "Bicara sekarang." else "Rekam sekali, lalu coba semua suara di bawah.")
            return@Column
        }
        Note("Rekaman ${"%.1f".format(take.size / Engine.RATE.toFloat())} detik. Ketuk suara lain untuk mengganti.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val w = Modifier.weight(1f)
            OutlinedButton({ if (m.playing) m.stopPlaying() else m.play() }, w) {
                Text(if (m.playing) "Berhenti" else "Putar")
            }
            OutlinedButton({ m.save() }, w, enabled = !m.busy) { Text("Simpan") }
            Button({ m.share(open) }, w, enabled = !m.busy) { Text("Bagikan") }
        }
    }
}

@Composable
private fun LivePane(m: AppModel, withMic: (() -> Unit) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(if (m.live) "Stop" else "Mulai", m.live, m.level) { withMic(m::toggleLive) }
        Note("Dengar suaramu yang sudah diubah lewat headset. Hanya kamu yang mendengarnya.")
    }
}

@Composable
private fun MicPane(m: AppModel) {
    LaunchedEffect(Unit) { m.watchMic() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (m.micAccess) {
            Access.NOT_RUNNING -> Card(
                "Nyalakan Shizuku dulu",
                "Mic virtual tidak butuh root, tapi butuh izin yang diberikan aplikasi Shizuku.\n\n" +
                    "1. Pasang Shizuku.\n" +
                    "2. Aktifkan Opsi pengembang dan Debugging nirkabel.\n" +
                    "3. Di Shizuku, pilih mulai lewat Debugging nirkabel.\n" +
                    "4. Kembali ke sini.\n\n" +
                    "Shizuku harus dinyalakan lagi setiap HP di-restart.",
            )
            Access.NO_PERMISSION -> Card("Izinkan lewat Shizuku", "Shizuku sudah jalan. Tinggal beri izin untuk aplikasi ini.") {
                Button(m::askMicPermission) { Text("Beri izin") }
            }
            Access.READY -> {
                BigButton(
                    if (!m.micConnected) "Menyiapkan" else if (m.micOn) "Matikan" else "Nyalakan",
                    m.micOn, m.level, m.micConnected, m::toggleMic,
                )
                MicStatus(m)
            }
        }
    }
}

@Composable
private fun MicStatus(m: AppModel) {
    if (!m.micOn) {
        Note("Nyalakan sebelum masuk ke telepon atau voice chat, supaya aplikasinya langsung memakai suara ini.")
        return
    }
    if (m.micMuted) {
        Card(
            "Mic dibisukan Android",
            "Aplikasi lain merekam dengan cara biasa, dan Android hanya memberi mic ke satu aplikasi. " +
                "Untuk voice note, pakai tab Rekam lalu Bagikan.",
        )
    }
    if (m.micClients.isEmpty()) {
        Note("Aktif. Belum ada aplikasi yang memakai mic. Tetap menyala walau aplikasi ini ditutup.")
    }
    m.micClients.forEach { c ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(c.name, fontWeight = FontWeight.SemiBold)
            when {
                c.muted -> Text("dibisukan Android", color = Coral)
                c.changed -> Text("suara diubah", color = Mint)
                else -> Text("masih mic asli, masuk ulang", color = Coral)
            }
        }
    }
}

@Composable
private fun Card(title: String, body: String, action: @Composable (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(body, color = Muted, style = MaterialTheme.typography.bodyMedium)
        action?.invoke()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Presets(m: AppModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Suara", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Engine.presets.forEach { p ->
                val on = p.id == m.preset
                val shape = RoundedCornerShape(12.dp)
                Text(
                    p.name,
                    Modifier
                        .clip(shape)
                        .background(if (on) Coral else Color.Transparent)
                        .border(1.dp, if (on) Coral else Line, shape)
                        .selectable(on, role = Role.RadioButton) { m.choose(p.id) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    color = if (on) Ink else Text,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

private class Knob(
    val name: String,
    val index: Int,
    val range: ClosedFloatingPointRange<Float>,
    val show: (Float) -> String,
)

private val percent = { v: Float -> "${(v * 100).roundToInt()}%" }
private val steps = { v: Float -> "%+.1f".format(v) }

private val Knobs = listOf(
    Knob("Nada", P.PITCH, -12f..12f, steps),
    Knob("Warna suara", P.FORMANT, -8f..8f, steps),
    Knob("Robot", P.ROBOT_HZ, 0f..300f) { if (it < 40f) "mati" else "${it.roundToInt()} Hz" },
    Knob("Bisikan", P.WHISPER, 0f..1f, percent),
    Knob("Serak", P.DRIVE, 0f..1f, percent),
    Knob("Ramai", P.CHORUS, 0f..1f, percent),
    Knob("Jeda gema", P.ECHO_MS, 0f..900f) { "${it.roundToInt()} ms" },
    Knob("Kuat gema", P.ECHO_MIX, 0f..0.8f, percent),
    Knob("Ruangan", P.REVERB, 0f..1f, percent),
    Knob("Volume", P.GAIN, -24f..24f) { "%+.0f dB".format(it) },
)

@Composable
private fun Mixer(m: AppModel) {
    var openMixer by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton({ openMixer = !openMixer }, contentPadding = PaddingValues(0.dp)) {
            Text(if (openMixer) "Tutup racikan" else "Racik sendiri", color = Mint)
        }
        if (openMixer) Knobs.forEach { k ->
            val v = m.params[k.index]
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(k.name)
                Text(k.show(v), color = Muted)
            }
            Slider(
                value = v.coerceIn(k.range),
                onValueChange = { m.tweak(k.index, it) },
                valueRange = k.range,
                onValueChangeFinished = { if (m.mode == Mode.RECORD && m.take != null && !m.recording) m.play() },
            )
        }
    }
}
