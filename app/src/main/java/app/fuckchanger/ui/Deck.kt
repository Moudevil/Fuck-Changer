package app.fuckchanger.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.audio.Engine
import app.fuckchanger.mic.VirtualMicClient.Access

/**
 * What you work with: the voice you have now, the sound, the buttons and the
 * mode. It never scrolls and sits where the thumb is.
 */
@Composable
fun Deck(m: AppModel, wave: WaveState, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit, tune: () -> Unit) {
    val ready = m.mode != Mode.MIC || m.micAccess == Access.READY
    val t = LocalTones.current
    Row(Modifier.fillMaxWidth().padding(horizontal = Side), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                if (ready) m.voice?.name ?: "Racikan" else "Mic virtual",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                status(m),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = t.muted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (ready) InlineAction(Icons.Tune, "Racik", Modifier.clip(Block).background(t.tile), onClick = tune)
    }
    when (m.mode) {
        Mode.RECORD -> {
            Sound { Wave(m, wave, Modifier.fillMaxSize()) }
            Controls(m, wave, withMic, open)
        }
        Mode.LIVE -> {
            Sound {
                if (m.live) Wave(m, wave, Modifier.fillMaxSize())
                else Hint(if (m.voice?.ai != null) LIGHT else "Untuk mencoba suara sebelum dipakai. Yang terdengar di headset adalah suaramu yang sudah diubah.")
            }
            Main(if (m.live) "Berhenti" else "Mulai live", if (m.live) Icons.Stop else Icons.Headset, m.live) {
                withMic(m::toggleLive)
            }
        }
        Mode.MIC -> {
            LaunchedEffect(Unit) { m.watchMic() }
            if (!ready) Spacer(Modifier.height(16.dp))
            when (m.micAccess) {
                Access.NOT_RUNNING -> GetShizuku(m)
                Access.NO_PERMISSION -> Main("Beri izin", onClick = m::askMicPermission)
                Access.READY -> {
                    Sound {
                        if (m.micOn) Wave(m, wave, Modifier.fillMaxSize())
                        else Hint(if (m.voice?.ai != null) LIGHT else "Untuk Discord, WhatsApp, Telegram, live streaming, dan game.")
                    }
                    if (m.micOn && m.micClients.isNotEmpty()) Clients(m)
                    Main(
                        if (m.micOn) "Matikan mic virtual" else "Nyalakan mic virtual",
                        if (m.micOn) Icons.Stop else Icons.Cast, m.micOn, m.micConnected, m::toggleMic,
                    )
                }
            }
        }
    }
    ModeBar(m.mode, m::switchTo, Modifier.padding(horizontal = Side).fillMaxWidth())
}

private const val LIGHT = "AI hanya untuk rekaman. Di sini suara ini memakai versi ringan."

private fun duration(seconds: Int) = when {
    seconds < 1 -> "sebentar"
    seconds < 90 -> "sekitar $seconds detik"
    else -> "sekitar ${(seconds + 30) / 60} menit"
}

/** One line about what is happening now. */
fun status(m: AppModel): String = when (m.mode) {
    Mode.RECORD -> when {
        m.recording -> "Merekam. Ketuk lagi kalau sudah selesai."
        m.aiLeft != null -> "AI bekerja, ${duration(m.aiLeft!!)} lagi."
        m.busy -> "Memproses audio…"
        m.preparing && m.voice?.ai != null -> if (m.aiIsNew) "Menyiapkan AI. Hanya lama sekali ini." else "Menyiapkan AI…"
        m.preparing -> "Menyiapkan suara…"
        m.take == null -> "Ketuk mic untuk merekam."
        m.tweaked -> "Sudah diubah, belum disimpan."
        else -> "Rekaman %.0f detik".format(m.take!!.size / Engine.RATE.toFloat())
    }
    Mode.LIVE -> if (m.live) "Kamu mendengar suaramu yang sudah diubah." else "Pasang headset kabel, lalu ketuk."
    Mode.MIC -> when (m.micAccess) {
        Access.NOT_RUNNING -> "Perlu Shizuku, tanpa root."
        Access.NO_PERMISSION -> "Shizuku sudah jalan. Tinggal beri izin."
        Access.READY -> when {
            !m.micConnected -> "Menghubungi Shizuku…"
            !m.micOn -> "Ketuk, lalu buka aplikasi apa saja."
            m.micClients.isEmpty() -> "Menyala. Belum ada yang memakai mic."
            else -> "Menyala, walau aplikasi ini ditutup."
        }
    }
}

/** Room for the wave, or for a line about what this mode is for. The same height in every mode. */
@Composable
private fun Sound(content: @Composable () -> Unit) = Box(
    Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 12.dp).height(56.dp), Alignment.CenterStart,
) { content() }

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

/** Height of the row with the main button, so the voices above stay put when the mode changes. */
private val RowHeight = 84.dp

@Composable
private fun Main(label: String, icon: ImageVector? = null, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(start = Side, end = Side, bottom = 12.dp), Alignment.Center) {
        SolidButton(label, icon, active, enabled, onClick)
    }

/** Recording in the middle, what goes in on the left, what comes out on the right. */
@Composable
private fun Controls(m: AppModel, wave: WaveState, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val picker = rememberAudioPicker(m, m::importAudio)
    val idle = !m.busy && !m.recording
    val ready = idle && m.take != null
    val each = Modifier.weight(1f)
    Action(Icons.Import, "Impor", each, idle) { picker() }
    if (m.playing) Action(Icons.Stop, "Stop", each, onClick = m::stopPlaying)
    else Action(Icons.Play, "Putar", each, ready && !m.preparing, m::play)
    RecordButton(m, wave) { withMic(m::toggleRecording) }
    Action(Icons.Save, "Simpan", each, ready, m::save)
    Action(Icons.Share, "Bagikan", each, ready) { m.share(open) }
}

/** Round while waiting, square and red while the mic is open. The ring follows your voice. */
@Composable
private fun RecordButton(m: AppModel, wave: WaveState, onClick: () -> Unit) {
    val t = LocalTones.current
    val on = m.recording
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val size by animateFloatAsState(if (pressed) 0.93f else 1f, spring(0.5f, 500f), label = "size")
    val fill by animateColorAsState(if (on) t.alert else t.mark, label = "fill")
    val corner by animateDpAsState(if (on) 20.dp else 34.dp, spring(0.7f, 500f), label = "corner")
    val shape = RoundedCornerShape(corner)
    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .size(68.dp)
            .focusRing(shape)
            .drawBehind {
                wave.tick
                if (on) {
                    val grow = 9.dp.toPx() * m.level.coerceIn(0f, 1f)
                    drawRoundRect(
                        t.alert.copy(alpha = 0.35f), Offset(-grow, -grow),
                        Size(this.size.width + 2 * grow, this.size.height + 2 * grow), CornerRadius(corner.toPx() + grow),
                    )
                }
            }
            .graphicsLayer { scaleX = size; scaleY = size }
            .alpha(if (m.busy) 0.5f else 1f)
            .clip(shape)
            .background(fill)
            .clickable(touch, indication = null, enabled = !m.busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (on) "Selesai merekam" else "Mulai merekam" },
        Alignment.Center,
    ) {
        Icon(if (on) Icons.Stop else Icons.Mic, null, Modifier.size(32.dp), tint = if (on) t.onAlert else t.onMark)
    }
}

private const val SHIZUKU = "shizuku.rikka.app/download"

@Composable
private fun GetShizuku(m: AppModel) {
    val context = LocalContext.current
    val shizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
    Main(if (shizuku == null) "Unduh Shizuku" else "Buka Shizuku") {
        try {
            context.startActivity(shizuku ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://$SHIZUKU")))
        } catch (_: ActivityNotFoundException) {
            m.message = "Tidak ada browser di HP ini. Alamatnya $SHIZUKU"
        }
    }
}

/** Shown in place of the voices until the virtual mic can work. */
@Composable
fun MicSetup() = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Side, 20.dp), Arrangement.spacedBy(16.dp),
) {
    Text("Pakai suaramu di aplikasi apa saja", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
    listOf(
        "Pasang Shizuku.",
        "Di Setelan HP, nyalakan Opsi pengembang, lalu Debugging nirkabel.",
        "Di Shizuku, pilih mulai lewat Debugging nirkabel.",
        "Kembali ke sini. Ulangi langkah 3 setiap HP selesai di-restart.",
    ).forEachIndexed { i, step ->
        Row {
            Text("${i + 1}.", Modifier.width(28.dp), color = LocalTones.current.muted, style = MaterialTheme.typography.bodyLarge)
            Text(step, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Who is listening right now, and whether they get the changed voice. */
@Composable
private fun Clients(m: AppModel) {
    val t = LocalTones.current
    Column(Modifier.padding(start = Side, end = Side, bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
        if (m.micMuted) {
            Note("Android membisukan mic ini karena aplikasi lain merekam. Untuk aplikasi itu, pakai Rekam lalu Bagikan.", color = t.alert)
        }
        m.micClients.forEach { c ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                Text(
                    c.name, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                when {
                    c.muted -> Text("dibisukan Android", color = t.alert)
                    c.changed -> Text("suara diubah")
                    else -> Text("masih mic asli", color = t.alert)
                }
            }
        }
    }
}
