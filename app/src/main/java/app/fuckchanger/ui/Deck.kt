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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.audio.Engine
import app.fuckchanger.mic.VirtualMicClient.Access

/**
 * The half of the screen you work with: the voice you have now, the sound, and
 * the buttons. It never scrolls and sits where the thumb is.
 */
@Composable
fun Deck(m: AppModel, wave: WaveState, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit, tune: () -> Unit) {
    val ready = m.mode != Mode.MIC || m.micAccess == Access.READY
    Row(Modifier.fillMaxWidth().padding(start = Side, end = 12.dp), Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            BasicText(
                if (ready) m.voice?.name ?: "Racikan" else "Mic virtual",
                Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.displaySmall.copy(color = LocalTones.current.text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 40.sp),
            )
            Text(
                status(m),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (ready) InlineAction(Icons.Tune, "Racik", onClick = tune)
    }
    when (m.mode) {
        Mode.RECORD -> {
            val label = if (m.recording) "Selesai merekam" else "Rekam"
            Lens(m, wave, if (m.recording) Icons.Stop else Icons.Mic, label, m.recording, !m.busy) {
                withMic(m::toggleRecording)
            }
            Actions(m, open)
        }
        Mode.LIVE -> {
            val label = if (m.live) "Berhenti" else "Mulai live"
            Lens(m, wave, if (m.live) Icons.Stop else Icons.Headset, label, m.live) { withMic(m::toggleLive) }
            Footer(if (m.voice?.ai != null) LIGHT else "Suaramu terdengar di headset, untuk mencoba sebelum dipakai.")
        }
        Mode.MIC -> {
            LaunchedEffect(Unit) { m.watchMic() }
            when (m.micAccess) {
                Access.NOT_RUNNING -> GetShizuku(m)
                Access.NO_PERMISSION -> Box(Modifier.padding(horizontal = Side, vertical = 16.dp)) {
                    SolidButton("Beri izin", onClick = m::askMicPermission)
                }
                Access.READY -> {
                    val label = if (m.micOn) "Matikan mic virtual" else "Nyalakan mic virtual"
                    Lens(m, wave, if (m.micOn) Icons.Stop else Icons.Cast, label, m.micOn, m.micConnected, m::toggleMic)
                    if (m.micOn && m.micClients.isNotEmpty()) Clients(m)
                    else Footer(if (m.voice?.ai != null) LIGHT else "Untuk Discord, WhatsApp, Telegram, live streaming, dan game.")
                }
            }
        }
    }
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

/**
 * The main button is a lens lying on the sound wave, so the wave bends as it
 * passes underneath: that is what the app does to a voice. It lifts when
 * pressed and swells with your voice while the mic is open.
 */
@Composable
private fun Lens(
    m: AppModel,
    wave: WaveState,
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tones = LocalTones.current
    val behind = rememberBackdrop()
    val glass = rememberGlass()
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val lift by animateFloatAsState(if (pressed) 1f else 0f, spring(0.45f, 420f), label = "lift")
    val fill by animateColorAsState(if (active) tones.alert else tones.mark, label = "fill")
    val corner by animateDpAsState(if (active) 20.dp else 40.dp, spring(0.7f, 500f), label = "corner")

    Box(Modifier.fillMaxWidth().height(148.dp), Alignment.Center) {
        Box(Modifier.fillMaxSize().behindGlass(behind).background(tones.ground)) {
            Wave(m, wave, Modifier.fillMaxSize().padding(vertical = 18.dp))
        }
        Box(
            Modifier
                .size(134.dp)
                .focusRing(CircleShape)
                .holdsGlass(glass)
                .drawBehind {
                    wave.tick
                    val voice = if (active) m.level.coerceIn(0f, 1f) else 0f
                    val grow = (6 * lift + 8 * voice).dp.toPx()
                    val g = Glass(
                        radius = 100.dp, bezel = 30.dp, depth = (40 + 10 * lift).dp, zoom = 1.5f + 0.25f * lift + 0.3f * voice,
                        split = 0.14f, tint = tones.text.copy(alpha = 0.06f),
                    )
                    with(glass) { draw(behind, g, Offset(-grow, -grow), Size(size.width + 2 * grow, size.height + 2 * grow)) }
                }
                .clip(CircleShape)
                .clickable(touch, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            Alignment.Center,
        ) {
            // The dark gap keeps the button readable on top of a loud wave.
            Box(Modifier.size(94.dp).clip(RoundedCornerShape(corner + 7.dp)).background(tones.ground))
            Box(
                Modifier.size(80.dp).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(corner)).background(fill),
                Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(38.dp), tint = if (active) tones.onAlert else tones.onMark)
            }
        }
    }
}

/** The row under the lens is this tall in every mode, so the voices above stay put. */
private val RowHeight = 68.dp

@Composable
private fun Footer(text: String) = Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = Side), Alignment.Center) {
    Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

@Composable
private fun Actions(m: AppModel, open: (Intent) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val picker = rememberAudioPicker(m, m::importAudio)
    val idle = !m.busy && !m.recording
    val ready = idle && m.take != null
    val each = Modifier.weight(1f)
    Action(Icons.Import, "Impor", each, idle) { picker() }
    if (m.playing) Action(Icons.Stop, "Stop", each, onClick = m::stopPlaying)
    else Action(Icons.Play, "Putar", each, ready && !m.preparing, m::play)
    Action(Icons.Save, "Simpan", each, ready, m::save)
    Action(Icons.Share, "Bagikan", each, ready) { m.share(open) }
}

private const val SHIZUKU = "shizuku.rikka.app/download"

@Composable
private fun GetShizuku(m: AppModel) = Box(Modifier.padding(horizontal = Side, vertical = 16.dp)) {
    val context = LocalContext.current
    val shizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
    SolidButton(if (shizuku == null) "Unduh Shizuku" else "Buka Shizuku") {
        try {
            context.startActivity(shizuku ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://$SHIZUKU")))
        } catch (_: ActivityNotFoundException) {
            m.message = "Tidak ada browser di HP ini. Alamatnya $SHIZUKU"
        }
    }
}

/** Shown in place of the voices until the virtual mic can work. */
@Composable
fun MicSetup() = Column(Modifier.padding(horizontal = Side), Arrangement.spacedBy(20.dp)) {
    Text("Pakai suaramu di aplikasi apa saja", Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
    listOf(
        "Pasang Shizuku.",
        "Di Setelan HP, nyalakan Opsi pengembang, lalu Debugging nirkabel.",
        "Di Shizuku, pilih mulai lewat Debugging nirkabel.",
        "Kembali ke sini. Ulangi langkah 3 setiap HP selesai di-restart.",
    ).forEachIndexed { i, step ->
        Row {
            Text("${i + 1}", Modifier.width(44.dp), style = MaterialTheme.typography.headlineMedium)
            Text(step, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Who is listening right now, and whether they get the changed voice. */
@Composable
private fun Clients(m: AppModel) {
    val t = LocalTones.current
    Column(Modifier.heightIn(min = 64.dp).padding(horizontal = Side, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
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
