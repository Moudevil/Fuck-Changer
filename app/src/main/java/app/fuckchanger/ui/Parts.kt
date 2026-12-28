package app.fuckchanger.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel

val Block = RoundedCornerShape(14.dp)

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
fun Modifier.focusRing(shape: Shape = Block) = this then FocusRing(shape)

private data class FocusRing(val shape: Shape) : ModifierNodeElement<FocusRingNode>() {
    override fun create() = FocusRingNode(shape)
    override fun update(node: FocusRingNode) {
        node.shape = shape
        node.invalidateDraw()
    }
}

private class FocusRingNode(var shape: Shape) : Modifier.Node(), FocusEventModifierNode, DrawModifierNode,
    CompositionLocalConsumerModifierNode {
    private var on = false

    override fun onFocusEvent(focusState: FocusState) {
        if (on == focusState.isFocused) return
        on = focusState.isFocused
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!on) return
        val color = currentValueOf(LocalTones).text
        drawOutline(shape.createOutline(size, layoutDirection, this), color, style = Stroke(3.dp.toPx()))
    }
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
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Text(label, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

/** The one filled button on the page. [active] means the mic is open. */
@Composable
fun SolidButton(
    label: String, icon: ImageVector? = null, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    val t = LocalTones.current
    val color = if (active) t.onAlert else t.onMark
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing()
            .alpha(if (enabled) 1f else 0.5f)
            .clip(Block)
            .background(if (active) t.alert else t.mark)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = color)
        Text(label, color = color, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = LocalTones.current.muted) =
    Text(text, modifier, color = color, style = MaterialTheme.typography.bodyMedium)
