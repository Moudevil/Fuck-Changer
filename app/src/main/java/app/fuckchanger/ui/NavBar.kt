package app.fuckchanger.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.fuckchanger.Mode
import kotlinx.coroutines.launch

private val Mode.icon
    get() = when (this) {
        Mode.RECORD -> Icons.Mic
        Mode.LIVE -> Icons.Headset
        Mode.MIC -> Icons.Cast
    }

val NavHeight = 66.dp
private val Inset = 5.dp

/**
 * A glass bar over the page, with a drop that sits on the current tab. Holding
 * the drop swells it into a lens that can be dragged to another tab. The mode
 * only changes on release, because passing over a tab would stop a recording.
 *
 * [redraw] reads whatever moves behind the bar.
 */
@Composable
fun NavBar(page: Backdrop, current: Mode, pick: (Mode) -> Unit, modifier: Modifier, redraw: () -> Any?) {
    val tones = LocalTones.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val modes = Mode.entries
    val bar = rememberGlass()
    val drop = rememberGlass()
    val chosen = rememberBackdrop()
    val spot = remember { Animatable(current.ordinal.toFloat()) }
    val held = remember { Animatable(0f) }
    val pickNow by rememberUpdatedState(pick)

    LaunchedEffect(current) { spot.animateTo(current.ordinal.toFloat(), spring(0.72f, 420f)) }

    // Dark enough on its own for the labels, whatever scrolls behind.
    val plate = Glass(
        radius = NavHeight / 2, bezel = 18.dp, depth = (-20).dp, split = 0.12f, blur = 3.dp,
        rim = 0.8f, tint = tones.panel.copy(alpha = 0.74f),
    )

    fun rect(size: Size, inset: Float): Pair<Offset, Size> {
        val one = (size.width - 2 * inset) / modes.size
        val grow = held.value * inset * 1.5f
        val tall = size.height - 2 * inset
        return Offset(inset + spot.value * one - grow, inset - grow) to Size(one + 2 * grow, tall + 2 * grow)
    }

    Box(
        modifier
            .height(NavHeight)
            .holdsGlass(bar)
            .drawBehind {
                redraw()
                with(bar) { draw(page, plate, Offset.Zero, size) }
            },
    ) {
        // The real tabs, hidden where the drop covers them.
        Tabs(
            current, tones.text, pick,
            Modifier.selectableGroup().drawWithContent {
                val (at, s) = rect(size, Inset.toPx())
                val hole = Path().apply {
                    addRoundRect(RoundRect(at.x, at.y, at.x + s.width, at.y + s.height, s.height / 2, s.height / 2))
                }
                clipPath(hole, ClipOp.Difference) { this@drawWithContent.drawContent() }
            },
        )
        // The same tabs in the drop's colours, seen only through it.
        Tabs(current, tones.onMark, null, Modifier.clearAndSetSemantics { }.behindGlass(chosen, show = false))
        Box(
            Modifier
                .fillMaxSize()
                .holdsGlass(drop)
                .drawBehind {
                    val (at, s) = rect(size, Inset.toPx())
                    val h = held.value
                    val g = Glass(
                        radius = NavHeight, bezel = 16.dp, depth = 12.dp * h, zoom = 1f + 0.16f * h,
                        split = 0.2f * h, rim = 0.35f + 0.65f * h, under = tones.mark,
                    )
                    with(drop) { draw(chosen, g, at, s) }
                }
                .pointerInput(modes) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val inset = Inset.toPx()
                        val one = (size.width - 2 * inset) / modes.size
                        fun spotAt(x: Float) = ((x - inset) / one - 0.5f).coerceIn(0f, modes.lastIndex.toFloat())
                        var over = spotAt(down.position.x)
                        var tick = Math.round(over)
                        scope.launch { held.animateTo(1f, spring(0.6f, 700f)) }
                        scope.launch { spot.animateTo(tick.toFloat(), spring(0.75f, 600f)) }
                        val finished = horizontalDrag(down.id) { change ->
                            change.consume()
                            over = spotAt(change.position.x)
                            if (Math.round(over) != tick) {
                                tick = Math.round(over)
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                            scope.launch { spot.snapTo(over) }
                        }
                        scope.launch { held.animateTo(0f, spring(0.55f, 500f)) }
                        if (!finished) tick = -1
                        val to = modes.getOrNull(tick)
                        scope.launch { spot.animateTo((to?.ordinal ?: tick.coerceAtLeast(0)).toFloat(), spring(0.72f, 420f)) }
                        if (to != null) pickNow(to)
                    }
                },
        )
    }
}

@Composable
private fun Tabs(current: Mode, color: Color, pick: ((Mode) -> Unit)?, modifier: Modifier) {
    Row(modifier.fillMaxSize().padding(Inset)) {
        Mode.entries.forEach { mode ->
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (pick == null) Modifier
                        else Modifier.focusRing(CircleShape).selectable(mode == current, role = Role.Tab) { pick(mode) },
                    ),
                Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                Icon(mode.icon, null, Modifier.size(22.dp), tint = color)
                Text(mode.title, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}
