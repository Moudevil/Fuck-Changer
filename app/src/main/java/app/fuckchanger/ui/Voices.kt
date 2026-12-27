package app.fuckchanger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fuckchanger.AI
import app.fuckchanger.AppModel
import app.fuckchanger.CUSTOM
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.Voice

/** Every voice as a word, set like the timetable of a gig: what kind on the left, who is on at the right. */
@Composable
fun Voices(m: AppModel) {
    val groups = remember { Engine.presets.groupBy { it.group } }
    Column {
        Slot(AI, last = false) {
            Column {
                Words(m.aiVoices, m)
                Imitate(m)
            }
        }
        if (m.custom.isNotEmpty()) Slot(CUSTOM, last = false) { Custom(m) }
        groups.entries.forEachIndexed { i, (name, voices) -> Slot(name, last = i == groups.size - 1) { Words(voices, m) } }
    }
}

/** With large text there is no room for two columns, so the name moves on top. */
@Composable
private fun Slot(name: String, last: Boolean, content: @Composable () -> Unit) {
    val label = @Composable { modifier: Modifier ->
        Text(
            name, modifier.semantics { heading() },
            color = LocalTones.current.muted, style = MaterialTheme.typography.labelMedium,
        )
    }
    if (LocalDensity.current.fontScale > 1.15f) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            label(Modifier.padding(start = 8.dp, top = 4.dp))
            content()
        }
    } else {
        Row(Modifier.padding(start = Side, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
            label(Modifier.width(78.dp).padding(top = 16.dp))
            content()
        }
    }
    if (!last) {
        Box(Modifier.fillMaxWidth().padding(horizontal = Side).height(1.dp).background(LocalTones.current.line.copy(alpha = 0.5f)))
    }
}

@Composable
private fun Words(voices: List<Voice>, m: AppModel) = FlowRow(Modifier.selectableGroup()) {
    val t = LocalTones.current
    voices.forEach { v ->
        val on = v.id == m.voiceId
        Text(
            v.name,
            Modifier
                .focusRing()
                .clip(Cut)
                .background(if (on) t.mark else t.ground)
                .selectable(on, role = Role.RadioButton) { m.choose(v) }
                .semantics { contentDescription = "${v.name}, ${v.hint}" }
                .padding(horizontal = 8.dp, vertical = 7.dp),
            color = if (on) t.onMark else t.text,
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

/** Makes a voice from somebody's recording. Says what it needs before asking for the file. */
@Composable
private fun Imitate(m: AppModel) {
    val picker = rememberAudioPicker(m, m::imitate)
    var asking by remember { mutableStateOf(false) }
    InlineAction(Icons.Add, if (m.busy) "Memproses…" else "Tiru suara orang", enabled = !m.busy) { asking = true }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Tiru suara orang") },
            text = {
                Text(
                    "Pilih rekaman satu orang berbicara, 5 detik atau lebih, tanpa musik. " +
                        "AI akan membuat rekamanmu bersuara mirip orang itu.\n\n" +
                        "Pakai suaramu sendiri atau orang yang sudah mengizinkan.",
                )
            },
            confirmButton = { TextButton({ asking = false; picker() }) { Text("Pilih rekaman") } },
            dismissButton = { TextButton({ asking = false }) { Text("Batal") } },
            shape = Block,
        )
    }
}

@Composable
private fun Custom(m: AppModel) {
    var deleting by remember { mutableStateOf<Voice?>(null) }
    Column {
        Words(m.custom, m)
        m.custom.firstOrNull { it.id == m.voiceId }?.let { v ->
            InlineAction(Icons.Trash, "Hapus ${v.name}", color = LocalTones.current.alert) { deleting = v }
        }
    }
    deleting?.let { v ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus ${v.name}?") },
            text = { Text("Suara ini tidak bisa dikembalikan.") },
            confirmButton = {
                TextButton({ m.deleteVoice(v); deleting = null }) { Text("Hapus", color = LocalTones.current.alert) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Batal") } },
            shape = Block,
        )
    }
}
