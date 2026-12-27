package app.fuckchanger.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.CUSTOM
import app.fuckchanger.Mode
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.Voice
import app.fuckchanger.mic.VirtualMicClient.Access

private val AUDIO = arrayOf("audio/*", "video/*", "application/ogg")

@Composable
fun App(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) {
    val accent by animateColorAsState(accentOf(m.voice?.group), label = "accent")
    MaterialTheme(colorScheme = colors(accent)) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(m.message) {
            m.message?.let {
                snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
                m.message = null
            }
        }
        var tuning by rememberSaveable { mutableStateOf(false) }
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = { ModeBar(m.mode, m::switchTo) },
        ) { pad ->
            Column(
                Modifier
                    .padding(pad)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Header(m)
                Stage(m, accent, withMic, open) { tuning = true }
                Voices(m)
            }
        }
        if (tuning) TuneSheet(m) { tuning = false }
    }
}

@Composable
private fun Header(m: AppModel) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Fuck Changer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
        val shape = CircleShape
        Row(
            Modifier
                .clip(shape)
                .background(if (m.denoise) Raised else Color.Transparent)
                .border(1.dp, if (m.denoise) Raised else Line, shape)
                .toggleable(m.denoise, role = Role.Switch) { m.toggleDenoise() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (m.denoise) Good else Line))
            Text(
                "Peredam bising",
                color = if (m.denoise) Paper else Muted,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun ModeBar(current: Mode, pick: (Mode) -> Unit) {
    NavigationBar(containerColor = Panel) {
        Mode.entries.forEach { mode ->
            val glyph = when (mode) {
                Mode.RECORD -> Icons.Mic
                Mode.LIVE -> Icons.Headset
                Mode.MIC -> Icons.Cast
            }
            NavigationBarItem(
                selected = mode == current,
                onClick = { pick(mode) },
                icon = { Icon(glyph, null) },
                label = { Text(mode.title) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Ink,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = Paper,
                    unselectedIconColor = Muted,
                    unselectedTextColor = Muted,
                ),
            )
        }
    }
}

/** The panel that shows the chosen voice and runs it. */
@Composable
private fun Stage(
    m: AppModel,
    accent: Color,
    withMic: (() -> Unit) -> Unit,
    open: (Intent) -> Unit,
    tune: () -> Unit,
) {
    val glow = Brush.verticalGradient(listOf(accent.copy(alpha = 0.34f).compositeOver(Panel), Panel))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(glow).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    m.voice?.name ?: "Racikan",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (m.tweaked) "Sudah diubah, belum disimpan" else m.voice?.hint.orEmpty(),
                    color = Paper.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            RoundAction(Icons.Tune, "Racik", onClick = tune)
        }
        when (m.mode) {
            Mode.RECORD -> RecordStage(m, accent, withMic, open)
            Mode.LIVE -> {
                Wave(m, m.live, accent)
                MainButton(if (m.live) Icons.Stop else Icons.Headset, if (m.live) "Berhenti" else "Mulai", m.live) {
                    withMic(m::toggleLive)
                }
                Note("Dengar suaramu sendiri lewat headset kabel.")
            }
            Mode.MIC -> MicStage(m, accent)
        }
    }
}

@Composable
private fun RecordStage(m: AppModel, accent: Color, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { it?.let(m::importAudio) }
    Wave(m, m.recording || m.playing, accent)
    MainButton(if (m.recording) Icons.Stop else Icons.Mic, if (m.recording) "Selesai" else "Rekam", m.recording) {
        withMic(m::toggleRecording)
    }
    val take = m.take
    val idle = !m.busy && !m.recording
    Note(
        when {
            m.recording -> "Bicara sekarang."
            m.busy -> "Memproses…"
            take == null -> "Rekam sekali, lalu coba semua suara."
            else -> "%.1f detik siap. Ketuk suara lain untuk mengganti.".format(take.size / Engine.RATE.toFloat())
        },
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        RoundAction(Icons.Import, "Impor", idle) { picker.launch(AUDIO) }
        val ready = idle && take != null
        if (m.playing) RoundAction(Icons.Stop, "Stop", onClick = m::stopPlaying)
        else RoundAction(Icons.Play, "Putar", ready, onClick = m::play)
        RoundAction(Icons.Save, "Simpan", ready, onClick = m::save)
        RoundAction(Icons.Share, "Bagikan", ready) { m.share(open) }
    }
}

@Composable
private fun MicStage(m: AppModel, accent: Color) {
    LaunchedEffect(Unit) { m.watchMic() }
    val context = LocalContext.current
    when (m.micAccess) {
        Access.NOT_RUNNING -> {
            val shizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            Steps(
                "Sekali siap, suaramu berubah di Discord, WhatsApp, Telegram, live streaming, dan game. " +
                    "Tanpa root, tapi perlu aplikasi Shizuku.",
                listOf(
                    if (shizuku == null) "Pasang Shizuku" else "Shizuku sudah terpasang",
                    "Nyalakan Opsi pengembang dan Debugging nirkabel di Setelan",
                    "Di Shizuku, pilih mulai lewat Debugging nirkabel",
                    "Kembali ke sini. Ulangi setiap HP di-restart",
                ),
            )
            Button(
                {
                    context.startActivity(
                        shizuku ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                    )
                },
                Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (shizuku == null) "Unduh Shizuku" else "Buka Shizuku", fontWeight = FontWeight.Bold) }
        }
        Access.NO_PERMISSION -> {
            Note("Shizuku sudah jalan. Tinggal beri izin untuk aplikasi ini.")
            Button(m::askMicPermission, Modifier.fillMaxWidth().height(52.dp)) {
                Text("Beri izin", fontWeight = FontWeight.Bold)
            }
        }
        Access.READY -> {
            Wave(m, m.micOn, accent)
            MainButton(
                if (m.micOn) Icons.Stop else Icons.Cast,
                if (!m.micConnected) "Menyiapkan" else if (m.micOn) "Matikan" else "Nyalakan",
                m.micOn, m.micConnected, m::toggleMic,
            )
            MicStatus(m)
        }
    }
}

@Composable
private fun MicStatus(m: AppModel) {
    if (!m.micOn) {
        Note("Setelah menyala, buka aplikasi apa saja: suaramu di sana ikut berubah.")
        return
    }
    if (m.micMuted) {
        Note("Android membisukan mic ini karena aplikasi lain merekam. Untuk aplikasi itu, pakai Rekam lalu Bagikan.", Bad)
    }
    if (m.micClients.isEmpty()) Note("Aktif, walau aplikasi ini ditutup. Belum ada yang memakai mic.")
    m.micClients.forEach { c ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Raised).padding(14.dp),
            Arrangement.SpaceBetween,
        ) {
            Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                c.muted -> Text("dibisukan Android", color = Bad)
                c.changed -> Text("suara diubah", color = Good)
                else -> Text("masih mic asli", color = Bad)
            }
        }
    }
}

@Composable
private fun Steps(intro: String, steps: List<String>) {
    Text(intro, color = Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        steps.forEachIndexed { i, s ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(Raised), Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                Text(s, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun MainButton(icon: ImageVector, label: String, active: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val fill by animateColorAsState(if (active) Paper else MaterialTheme.colorScheme.primary, label = "fill")
    Row(
        Modifier
            .fillMaxWidth()
            .height(68.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(22.dp))
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Arrangement.Center,
        Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = Ink)
        Spacer(Modifier.width(10.dp))
        Text(label, color = Ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Raised), Alignment.Center) {
            Icon(icon, null, tint = Paper)
        }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Note(text: String, color: Color = Paper.copy(alpha = 0.75f)) = Text(
    text,
    Modifier.fillMaxWidth(),
    color = color,
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
)

@Composable
private fun Voices(m: AppModel) {
    val groups = remember { Engine.presets.map { it.group }.distinct() + CUSTOM }
    var group by rememberSaveable { mutableStateOf(m.voice?.group ?: groups.first()) }
    // A new or imitated voice should be visible right away.
    LaunchedEffect(m.voiceId) { m.voice?.let { group = it.group } }
    var deleting by remember { mutableStateOf<Voice?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { g ->
                val on = g == group
                Text(
                    g,
                    Modifier
                        .clip(CircleShape)
                        .background(if (on) accentOf(g) else Panel)
                        .selectable(on, role = Role.Tab) { group = g }
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                    color = if (on) Ink else Muted,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (group == CUSTOM) Imitate(m)
        m.voices.filter { it.group == group }.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                row.forEach { v ->
                    VoiceCard(v, v.id == m.voiceId, Modifier.weight(1f), { deleting = v }.takeIf { group == CUSTOM }) {
                        m.choose(v)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    deleting?.let { v ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus ${v.name}?") },
            text = { Text("Suara ini tidak bisa dikembalikan.") },
            confirmButton = {
                TextButton({ m.deleteVoice(v); deleting = null }) { Text("Hapus", color = Bad) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Batal") } },
        )
    }
}

@Composable
private fun Imitate(m: AppModel) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { it?.let(m::imitate) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Tiru dari contoh suara", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Pilih rekaman seseorang, 5 detik atau lebih dan tanpa musik. Nada dan warna suaramu akan didekatkan " +
                "ke contoh itu. Pakai suara sendiri atau yang sudah mengizinkan.",
            color = Muted,
            style = MaterialTheme.typography.bodyMedium,
        )
        Button({ picker.launch(AUDIO) }, enabled = !m.busy) {
            Text(if (m.busy) "Memproses…" else "Pilih contoh", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun VoiceCard(v: Voice, on: Boolean, modifier: Modifier, delete: (() -> Unit)?, pick: () -> Unit) {
    val accent = accentOf(v.group)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (on) accent.copy(alpha = 0.22f).compositeOver(Panel) else Panel)
            .border(2.dp, if (on) accent else Color.Transparent, shape)
            .selectable(on, role = Role.RadioButton, onClick = pick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Glyph(v.params, accent, Modifier.fillMaxWidth().height(34.dp))
        Spacer(Modifier.height(4.dp))
        Text(v.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(v.hint, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (delete != null && on) {
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = delete).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Trash, null, Modifier.size(18.dp), tint = Bad)
                Text(" Hapus", color = Bad, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
