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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.CUSTOM
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.Voice

/**
 * Every voice as a word, set like the line-up on a poster. They all fit on
 * about one screen, so switching never takes more than one tap. The groups
 * read from their first word and the space between them.
 */
@Composable
fun Voices(m: AppModel) {
    val groups = remember { Engine.presets.groupBy { it.group }.values.toList() }
    Column(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(18.dp)) {
        groups.forEach { Words(it, m) }
        Spacer(Modifier.height(8.dp))
        Custom(m)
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
                .padding(horizontal = 8.dp, vertical = 6.dp),
            color = if (on) t.onMark else t.text,
            style = MaterialTheme.typography.headlineLarge,
        )
    }
}

@Composable
private fun Custom(m: AppModel) {
    val picker = rememberAudioPicker(m, m::imitate)
    var deleting by remember { mutableStateOf<Voice?>(null) }
    val inset = Modifier.padding(horizontal = 8.dp)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(CUSTOM, inset.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (m.custom.isEmpty()) {
            Note("Masih kosong. Isi dengan menyimpan racikanmu, atau tiru suara dari sebuah rekaman.", inset)
        } else {
            Words(m.custom, m)
            m.custom.firstOrNull { it.id == m.voiceId }?.let { v ->
                InlineAction(Icons.Trash, "Hapus ${v.name}", color = LocalTones.current.alert) { deleting = v }
            }
        }
        Column(inset, Arrangement.spacedBy(12.dp)) {
            SolidButton(if (m.busy) "Memproses…" else "Tiru dari contoh suara", !m.busy) { picker() }
            Note(
                "Pilih rekaman seseorang, 5 detik atau lebih dan tanpa musik. Nada dan warna suaramu didekatkan " +
                    "ke contoh itu. Pakai suaramu sendiri atau yang sudah mengizinkan.",
            )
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
