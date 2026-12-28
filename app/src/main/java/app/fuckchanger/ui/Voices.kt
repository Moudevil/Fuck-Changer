package app.fuckchanger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fuckchanger.AI
import app.fuckchanger.AppModel
import app.fuckchanger.CUSTOM
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.Voice
import kotlinx.coroutines.launch

/** Every voice in one list, by kind. The kinds at the top follow the list and jump to their part. */
@Composable
fun Voices(m: AppModel, across: Int) {
    val presets = remember { Engine.presets.groupBy { it.group } }
    val kinds = remember { listOf(AI, CUSTOM) + presets.keys }
    fun kindOf(v: Voice?) = kinds.indexOf(v?.group).coerceAtLeast(0)
    val list = rememberLazyListState(kindOf(m.voice))
    val scope = rememberCoroutineScope()
    // The last kinds may not reach the top of the screen, so a tap counts until the list is moved by hand.
    var tapped by rememberSaveable { mutableStateOf<Int?>(kindOf(m.voice)) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) tapped = null }
    val top by remember {
        derivedStateOf { if (!list.canScrollForward && list.canScrollBackward) kinds.lastIndex else list.firstVisibleItemIndex }
    }
    fun jump(i: Int) {
        tapped = i
        scope.launch { list.animateScrollToItem(i) }
    }
    // Shows a voice that was just made.
    var known by remember { mutableIntStateOf(m.custom.size) }
    LaunchedEffect(m.custom.size) {
        if (m.custom.size > known) jump(kinds.indexOf(CUSTOM))
        known = m.custom.size
    }

    Column {
        Kinds(kinds, tapped ?: top, ::jump)
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(Side, 4.dp, Side, 16.dp)) {
            items(kinds) { kind ->
                Column(Modifier.padding(bottom = 18.dp)) {
                    Text(
                        kind, Modifier.padding(top = 4.dp, bottom = 8.dp).semantics { heading() },
                        color = LocalTones.current.muted, style = MaterialTheme.typography.labelLarge,
                    )
                    when (kind) {
                        AI -> Grid(m.aiVoices, m, across)
                        CUSTOM -> Custom(m, across)
                        else -> Grid(presets.getValue(kind), m, across)
                    }
                }
            }
        }
    }
}

@Composable
private fun Kinds(kinds: List<String>, current: Int, pick: (Int) -> Unit) {
    val t = LocalTones.current
    val row = rememberLazyListState((current - 1).coerceAtLeast(0))
    // Keeps the neighbour on the left in view, so it is clear there is more.
    LaunchedEffect(current) { row.animateScrollToItem((current - 1).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().selectableGroup(), row, PaddingValues(horizontal = Side - 12.dp)) {
        itemsIndexed(kinds) { i, name ->
            val on = i == current
            Box(
                Modifier
                    .heightIn(min = 52.dp)
                    .focusRing()
                    .selectable(on, role = Role.Tab) { pick(i) }
                    .drawBehind {
                        if (on) {
                            val (inset, h) = 12.dp.toPx() to 3.dp.toPx()
                            drawRoundRect(
                                t.mark, Offset(inset, size.height - 3 * h), Size(size.width - 2 * inset, h), CornerRadius(h),
                            )
                        }
                    }
                    .padding(horizontal = 12.dp),
                Alignment.Center,
            ) {
                Text(name, color = if (on) t.text else t.muted, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
        }
    }
}

/** Voices in rows of [across]. [last] is one more tile that is not a voice. */
@Composable
private fun Grid(voices: List<Voice>, m: AppModel, across: Int, last: (@Composable (Modifier) -> Unit)? = null) {
    val tiles: List<@Composable (Modifier) -> Unit> = voices.map { v -> { mod -> VoiceTile(v, m, mod) } }
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(10.dp)) {
        (tiles + listOfNotNull(last)).chunked(across).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { it(Modifier.weight(1f)) }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun VoiceTile(v: Voice, m: AppModel, modifier: Modifier) {
    val t = LocalTones.current
    val on = v.id == m.voiceId
    Label(
        v.name, v.hint, if (on) t.onMark else t.text, if (on) t.onMark else t.muted,
        modifier
            .focusRing(Block)
            .clip(Block)
            .background(if (on) t.mark else t.tile)
            .selectable(on, role = Role.RadioButton) { m.choose(v) },
    )
}

@Composable
private fun Label(name: String, hint: String, color: Color, faint: Color, modifier: Modifier) =
    Column(modifier.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.Center) {
        Text(name, color = color, style = MaterialTheme.typography.titleMedium)
        Text(hint, color = faint, style = MaterialTheme.typography.bodySmall)
    }

/** Makes a voice from somebody's recording. Says what it needs before asking for the file. */
@Composable
private fun Imitate(m: AppModel, modifier: Modifier) {
    val t = LocalTones.current
    val picker = rememberAudioPicker(m, m::imitate)
    var asking by remember { mutableStateOf(false) }
    Row(
        modifier
            .focusRing(Block)
            .clip(Block)
            .border(1.5.dp, t.line, Block)
            .clickable(enabled = !m.busy, role = Role.Button) { asking = true }
            .alpha(if (m.busy) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(
            if (m.busy) "Memproses…" else "Tiru suara", "Dari rekaman", t.text, t.muted, Modifier.weight(1f),
        )
        Icon(Icons.Add, null, Modifier.padding(end = 12.dp).size(22.dp), tint = t.text)
    }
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
private fun Custom(m: AppModel, across: Int) {
    var deleting by remember { mutableStateOf<Voice?>(null) }
    Grid(m.custom, m, across) { Imitate(m, it) }
    val mine = m.custom.firstOrNull { it.id == m.voiceId }
    when {
        m.custom.isEmpty() -> Note("Suara yang kamu tiru atau simpan dari Racik muncul di sini.", Modifier.padding(top = 14.dp))
        mine != null -> InlineAction(
            Icons.Trash, "Hapus ${mine.name}", Modifier.padding(top = 8.dp), LocalTones.current.alert,
        ) { deleting = mine }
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
