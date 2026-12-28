package app.fuckchanger.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import kotlinx.coroutines.delay
import kotlin.math.sqrt

private const val SPAN = 160

/** Loudness while listening, or the finished recording. Everything drawn here is real audio. */
class WaveState {
    val history = FloatArray(SPAN)
    /** Part of the recording already played, 0..1. */
    var played = 0f
        internal set
    /** Read in a draw pass to redraw when the numbers above change. */
    var tick by mutableIntStateOf(0)
        internal set
}

@Composable
fun rememberWave(m: AppModel): WaveState {
    val s = remember { WaveState() }
    val listening = m.recording || m.live || m.micOn
    LaunchedEffect(listening, m.playing, m.mode) {
        s.history.fill(0f)
        s.played = 0f
        s.tick++
        while (listening || m.playing) {
            if (listening) {
                s.history.copyInto(s.history, 0, 1)
                // Square root: quiet speech should still move visibly.
                s.history[SPAN - 1] = sqrt(m.level.coerceIn(0f, 1f))
            }
            s.played = m.playedPart()
            s.tick++
            delay(45)
        }
    }
    return s
}

@Composable
fun Wave(m: AppModel, s: WaveState, modifier: Modifier) {
    val tones = LocalTones.current
    val peaks = m.peaks.takeIf { m.mode == Mode.RECORD && !m.recording }
    val listening = m.recording || m.live || m.micOn
    Canvas(modifier) {
        s.tick
        val w = 5.dp.toPx()
        val step = 8.dp.toPx()
        val n = (size.width / step).toInt()
        val left = (size.width - n * step + step - w) / 2
        fun bar(i: Int, level: Float, color: Color) {
            val h = (level * size.height).coerceAtLeast(4.dp.toPx())
            drawRoundRect(color, Offset(left + i * step, (size.height - h) / 2), Size(w, h), CornerRadius(1.dp.toPx()))
        }
        when {
            listening -> for (i in 0 until n) bar(i, s.history[(SPAN - n + i).coerceAtLeast(0)], tones.mark)
            peaks != null -> for (i in 0 until n) {
                val from = i * peaks.size / n
                val to = ((i + 1) * peaks.size / n).coerceIn(from + 1, peaks.size)
                var top = 0f
                for (k in from until to) top = maxOf(top, peaks[k])
                val ahead = m.playing && i >= s.played * n
                bar(i, top, if (ahead) tones.line else tones.mark)
            }
            // A flat line: nothing has been said yet.
            else -> 2.dp.toPx().let { drawRect(tones.line, Offset(0f, (size.height - it) / 2), Size(size.width, it)) }
        }
    }
}
