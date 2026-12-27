package app.fuckchanger.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel

/** Corners: cut-out words and buttons are nearly square, only glass is round. */
val Cut = RoundedCornerShape(4.dp)
val Block = RoundedCornerShape(10.dp)

/** Asks for an audio or video file. Some phones have no file picker at all, which must not crash the app. */
@Composable
fun rememberAudioPicker(m: AppModel, picked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(OpenDocument()) { it?.let(picked) }
    return {
        try {
            launcher.launch(arrayOf("audio/*", "video/*", "application/ogg"))
        } catch (_: ActivityNotFoundException) {
            m.message = "HP ini tidak punya pemilih file. Pasang aplikasi Files by Google dulu."
        }
    }
}

/** An outline for people using a keyboard or a switch; touch never shows it. */
fun Modifier.focusRing(shape: Shape = Cut) = composed {
    var on by remember { mutableStateOf(false) }
    val color = LocalTones.current.text
    onFocusChanged { on = it.isFocused }.then(if (on) Modifier.border(3.dp, color, shape) else Modifier)
}

/** An icon with its name underneath, without a box around it. */
@Composable
fun Action(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier
            .focusRing(Block)
            .clip(Block)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 60.dp)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** The same thing on one line. */
@Composable
fun InlineAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    color: Color = LocalTones.current.text,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .focusRing(Block)
            .clip(Block)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Text(label, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

/** The one filled button on a page that has no glass lens. */
@Composable
fun SolidButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val t = LocalTones.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing(Block)
            .clip(Block)
            .background(t.mark)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Alignment.Center,
    ) {
        Text(label, color = t.onMark, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = LocalTones.current.muted) =
    Text(text, modifier, color = color, style = MaterialTheme.typography.bodyMedium)
