package app.fuckchanger.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.mic.VirtualMicClient.Access

val Side = 16.dp

/** Pick a voice at the top, use it at the bottom, where the thumb is. */
@Composable
fun App(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) = AppTheme {
    var tuning by rememberSaveable { mutableStateOf(false) }
    val wave = rememberWave(m)
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints {
            // Side by side when there is no room to stack them.
            val wide = maxWidth > maxHeight && maxHeight < 560.dp
            val across = ((if (wide) maxWidth / 2 else maxWidth) / 170.dp).toInt().coerceIn(1, 4)
            if (wide) {
                Row {
                    Choice(m, across, WindowInsetsSides.Start + WindowInsetsSides.Bottom, Modifier.weight(1f).fillMaxHeight())
                    Panel(RectangleShape, WindowInsetsSides.End + WindowInsetsSides.Vertical, Modifier.weight(1f).fillMaxHeight()) {
                        Deck(m, wave, withMic, open) { tuning = true }
                    }
                }
            } else {
                Column {
                    Choice(m, across, WindowInsetsSides.Horizontal, Modifier.weight(1f).fillMaxWidth())
                    Panel(
                        RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom, Modifier.fillMaxWidth(),
                    ) {
                        Deck(m, wave, withMic, open) { tuning = true }
                    }
                }
            }
        }
    }
    if (tuning) TuneSheet(m) { tuning = false }
}

@Composable
private fun Panel(shape: Shape, edges: WindowInsetsSides, modifier: Modifier, content: @Composable () -> Unit) =
    Surface(modifier, shape, LocalTones.current.panel, LocalTones.current.text) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(edges)).padding(top = 14.dp, bottom = 10.dp),
            Arrangement.Center,
            Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp)) { content() }
        }
    }

@Composable
private fun Choice(m: AppModel, across: Int, edges: WindowInsetsSides, modifier: Modifier) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(m.message) {
        m.message?.let {
            snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            m.message = null
        }
    }
    Box(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(edges + WindowInsetsSides.Top)), Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp)) {
            if (m.mode == Mode.MIC && m.micAccess == Access.NOT_RUNNING) MicSetup() else Voices(m, across)
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter)) { Snackbar(it, shape = Block) }
    }
}
