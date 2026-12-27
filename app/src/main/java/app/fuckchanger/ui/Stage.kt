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

/** The voice you have now, and the button that uses it. */
@Composable
fun Stage(m: AppModel, wave: WaveState, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit, tune: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = Side, end = 12.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text("Fuck Changer", color = LocalTones.current.muted, style = MaterialTheme.typography.labelLarge)
        InlineAction(Icons.Tune, "Racik", onClick = tune)
    }
    Column(Modifier.padding(horizontal = Side)) {
        BasicText(
            m.voice?.name ?: "Racikan",
            Modifier.fillMaxWidth().semantics { heading() },
            style = MaterialTheme.typography.displayLarge.copy(color = LocalTones.current.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 34.sp, maxFontSize = 76.sp),
        )
        Note(if (m.tweaked) "Sudah diubah, belum disimpan" else m.voice?.hint.orEmpty())
    }
    Spacer(Modifier.height(12.dp))
    when (m.mode) {
        Mode.RECORD -> RecordStage(m, wave, withMic, open)
        Mode.LIVE -> {
            Lens(m, wave, if (m.live) Icons.Stop else Icons.Headset, if (m.live) "Berhenti" else "Mulai live", m.live) {
                withMic(m::toggleLive)
            }
            Status(if (m.live) "Kamu mendengar suaramu yang sudah diubah." else "Pasang headset kabel, lalu ketuk untuk mendengar suaramu.")
        }
        Mode.MIC -> MicStage(m, wave)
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

    Box(Modifier.fillMaxWidth().height(196.dp), Alignment.Center) {
        Box(Modifier.fillMaxSize().behindGlass(behind).background(tones.ground)) {
            Wave(m, wave, Modifier.fillMaxSize().padding(vertical = 16.dp))
        }
        Box(
            Modifier
                .size(148.dp)
                .focusRing(CircleShape)
                .holdsGlass(glass)
                .drawBehind {
                    wave.tick
                    val voice = if (active) m.level.coerceIn(0f, 1f) else 0f
                    val grow = (6 * lift + 8 * voice).dp.toPx()
                    val g = Glass(
                        radius = 100.dp, bezel = 34.dp, depth = (40 + 10 * lift).dp, zoom = 1.5f + 0.25f * lift + 0.3f * voice,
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

@Composable
private fun Status(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(horizontal = Side).semantics { liveRegion = LiveRegionMode.Polite },
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
)

@Composable
private fun RecordStage(m: AppModel, wave: WaveState, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) {
    val picker = rememberAudioPicker(m, m::importAudio)
    Lens(m, wave, if (m.recording) Icons.Stop else Icons.Mic, if (m.recording) "Selesai merekam" else "Rekam", m.recording, !m.busy) {
        withMic(m::toggleRecording)
    }
    val take = m.take
    Status(
        when {
            m.recording -> "Merekam. Ketuk lagi kalau sudah selesai."
            m.busy -> "Memproses audio…"
            m.preparing -> "Menyiapkan suara ${m.voice?.name}…"
            take == null -> "Ketuk untuk merekam, lalu coba semua suara."
            else -> "Rekaman %.0f detik. Ketuk suara lain untuk mengganti.".format(take.size / Engine.RATE.toFloat())
        },
    )
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val idle = !m.busy && !m.recording
        val ready = idle && take != null
        val each = Modifier.weight(1f)
        if (m.playing) Action(Icons.Stop, "Stop", each, onClick = m::stopPlaying)
        else Action(Icons.Play, "Putar", each, ready && !m.preparing, m::play)
        Action(Icons.Import, "Impor", each, idle) { picker() }
        Action(Icons.Save, "Simpan", each, ready, m::save)
        Action(Icons.Share, "Bagikan", each, ready) { m.share(open) }
    }
}

private const val SHIZUKU = "shizuku.rikka.app/download"

@Composable
private fun MicStage(m: AppModel, wave: WaveState) {
    LaunchedEffect(Unit) { m.watchMic() }
    val context = LocalContext.current
    when (m.micAccess) {
        Access.NOT_RUNNING -> Column(Modifier.padding(horizontal = Side).padding(top = 12.dp), Arrangement.spacedBy(16.dp)) {
            val shizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            Text(
                "Pakai suara ini di Discord, WhatsApp, Telegram, live streaming, dan game. " +
                    "Tidak perlu root, tapi perlu aplikasi Shizuku.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Steps(
                if (shizuku == null) "Pasang Shizuku." else "Shizuku sudah terpasang.",
                "Di Setelan HP, nyalakan Opsi pengembang, lalu Debugging nirkabel.",
                "Di Shizuku, pilih mulai lewat Debugging nirkabel.",
                "Kembali ke sini. Ulangi langkah 3 setiap HP selesai di-restart.",
            )
            SolidButton(if (shizuku == null) "Unduh Shizuku" else "Buka Shizuku") {
                try {
                    context.startActivity(shizuku ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://$SHIZUKU")))
                } catch (_: ActivityNotFoundException) {
                    m.message = "Tidak ada browser di HP ini. Alamatnya $SHIZUKU"
                }
            }
        }
        Access.NO_PERMISSION -> Column(Modifier.padding(horizontal = Side).padding(top = 12.dp), Arrangement.spacedBy(16.dp)) {
            Text("Shizuku sudah jalan. Tinggal beri izin untuk aplikasi ini.", style = MaterialTheme.typography.bodyLarge)
            SolidButton("Beri izin", onClick = m::askMicPermission)
        }
        Access.READY -> {
            val label = if (m.micOn) "Matikan mic virtual" else "Nyalakan mic virtual"
            Lens(m, wave, if (m.micOn) Icons.Stop else Icons.Cast, label, m.micOn, m.micConnected, m::toggleMic)
            Status(
                when {
                    !m.micConnected -> "Menghubungi Shizuku…"
                    !m.micOn -> "Ketuk untuk menyalakan, lalu buka aplikasi apa saja."
                    m.micClients.isEmpty() -> "Menyala, walau aplikasi ini ditutup. Belum ada yang memakai mic."
                    else -> "Menyala, walau aplikasi ini ditutup."
                },
            )
            if (m.micOn) Clients(m)
        }
    }
}

/** Who is listening right now, and whether they get the changed voice. */
@Composable
private fun Clients(m: AppModel) {
    val t = LocalTones.current
    Column(Modifier.padding(horizontal = Side, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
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

@Composable
private fun Steps(vararg steps: String) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    steps.forEachIndexed { i, s ->
        Row {
            Text("${i + 1}", Modifier.width(30.dp), style = MaterialTheme.typography.titleMedium)
            Text(s, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
