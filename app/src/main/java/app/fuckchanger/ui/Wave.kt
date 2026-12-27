package app.fuckchanger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.audio.P
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val BARS = 44

private fun DrawScope.bar(x: Float, width: Float, height: Float, color: Color) {
    val h = height.coerceAtLeast(width)
    drawRoundRect(color, Offset(x, (size.height - h) / 2), Size(width, h), CornerRadius(width / 2))
}

/** Scrolling loudness history while something is running. */
@Composable
fun Wave(m: AppModel, active: Boolean, accent: Color) {
    val history = remember { FloatArray(BARS) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        if (!active) history.fill(0f)
        tick++
        while (active) {
            history.copyInto(history, 0, 1)
            // Square root: quiet speech should still move visibly.
            history[BARS - 1] = sqrt(m.level.coerceIn(0f, 1f))
            tick++
            delay(45)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        tick // Redraw whenever the history moves.
        val step = size.width / BARS
        for (i in 0 until BARS) {
            val fade = if (active) 0.35f + 0.65f * i / BARS else 0.35f
            bar(i * step + step * 0.2f, step * 0.6f, history[i] * size.height, accent.copy(alpha = fade))
        }
    }
}

/** A small picture of a voice: more bars for a higher pitch, dots for a whisper, a fading row for echo. */
@Composable
fun Glyph(p: FloatArray, color: Color, modifier: Modifier) {
    val hz = p[P.TARGET_HZ].takeIf { it > 0f } ?: p[P.ROBOT_HZ].takeIf { it > 0f } ?: (140f * 2f.pow(p[P.PITCH] / 12f))
    val n = (3 + 3.2f * log2(hz / 70f)).roundToInt().coerceIn(4, 13)
    Canvas(modifier) {
        val w = 4.dp.toPx()
        val gap = ((size.width - n * w) / (n - 1)).coerceAtMost(12.dp.toPx())
        for (i in 0 until n) {
            val at = (i + 0.5f) / n
            val swell = sin(PI.toFloat() * at)
            val h = when {
                p[P.WHISPER] > 0.5f -> 0f
                p[P.ROBOT_HZ] > 0f -> 0.6f
                p[P.ECHO_MIX] > 0f -> (1f - at).pow(0.8f)
                else -> swell * (if (i % 2 == 0) 1f else 0.55f)
            }
            bar(i * (w + gap), w, h * size.height, color)
        }
    }
}
