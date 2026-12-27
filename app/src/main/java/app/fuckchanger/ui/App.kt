package app.fuckchanger.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import app.fuckchanger.Mode
import app.fuckchanger.mic.VirtualMicClient.Access
import kotlinx.coroutines.launch

val Side = 20.dp

/** Two halves in swapped colours: pick a voice in one, use it in the other. */
@Composable
fun App(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) = AppTheme {
    var tuning by rememberSaveable { mutableStateOf(false) }
    val wave = rememberWave(m)
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints {
            // Side by side when there is no room to stack them.
            if (maxWidth > maxHeight && maxHeight < 560.dp) {
                Row {
                    LineUp(m, WindowInsetsSides.Start, Modifier.weight(1f).fillMaxHeight())
                    Bottom(WindowInsetsSides.End, Modifier.weight(1f).fillMaxHeight(), Arrangement.Center) { Deck(m, wave, withMic, open) { tuning = true } }
                }
            } else {
                Column {
                    LineUp(m, WindowInsetsSides.Horizontal, Modifier.weight(1f).fillMaxWidth())
                    Bottom(WindowInsetsSides.Horizontal, Modifier.fillMaxWidth(), Arrangement.Top) { Deck(m, wave, withMic, open) { tuning = true } }
                }
            }
        }
    }
    if (tuning) TuneSheet(m) { tuning = false }
}

@Composable
private fun Bottom(
    edges: WindowInsetsSides, modifier: Modifier, arrangement: Arrangement.Vertical, content: @Composable () -> Unit,
) = Swapped {
    Surface(modifier) {
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(edges + WindowInsetsSides.Bottom))
                .padding(top = 14.dp, bottom = 6.dp),
            arrangement,
            Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp)) { content() }
        }
    }
}

/** Every voice, scrolling under the glass bar that picks the mode. */
@Composable
private fun LineUp(m: AppModel, edges: WindowInsetsSides, modifier: Modifier) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(m.message) {
        m.message?.let {
            snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            m.message = null
        }
    }
    val page = rememberBackdrop()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val tones = LocalTones.current
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val inside = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(edges))

    Box(modifier) {
        Box(Modifier.fillMaxSize().behindGlass(page).background(tones.ground), Alignment.TopCenter) {
            Column(
                Modifier
                    .verticalScroll(scroll)
                    .then(inside)
                    .widthIn(max = 600.dp)
                    .padding(top = top + BarHeight + 20.dp, bottom = 20.dp),
            ) {
                if (m.mode == Mode.MIC && m.micAccess == Access.NOT_RUNNING) MicSetup() else Voices(m)
            }
        }
        // Keeps the clock readable while words pass under it.
        Box(Modifier.fillMaxWidth().height(top).background(tones.ground.copy(alpha = 0.9f)))
        ModeBar(
            page, m.mode, { m.switchTo(it); scope.launch { scroll.animateScrollTo(0) } },
            inside
                .align(Alignment.TopCenter)
                .padding(top = top + 6.dp)
                .padding(horizontal = Side)
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
        ) { listOf(scroll.value, m.voiceId, m.custom, m.mode, m.micAccess) }
        SnackbarHost(snack, inside.align(Alignment.BottomCenter)) { Snackbar(it, shape = Block) }
    }
}
