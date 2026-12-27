package app.fuckchanger.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fuckchanger.AppModel
import kotlinx.coroutines.launch

val Side = 20.dp

@Composable
fun App(m: AppModel, withMic: (() -> Unit) -> Unit, open: (Intent) -> Unit) = AppTheme {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(m.message) {
        m.message?.let {
            snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            m.message = null
        }
    }
    var tuning by rememberSaveable { mutableStateOf(false) }
    val page = rememberBackdrop()
    val wave = rememberWave(m)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val tones = LocalTones.current
    val bars = WindowInsets.safeDrawing.asPaddingValues()

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().behindGlass(page).background(tones.ground), Alignment.TopCenter) {
                Column(
                    Modifier
                        .verticalScroll(scroll)
                        .widthIn(max = 600.dp)
                        // Room to scroll everything clear of the bar.
                        .padding(
                            top = bars.calculateTopPadding() + 8.dp,
                            bottom = bars.calculateBottomPadding() + NavHeight + 40.dp,
                        ),
                ) {
                    Stage(m, wave, withMic, open) { tuning = true }
                    Spacer(Modifier.height(20.dp))
                    NoiseSwitch(m)
                    Spacer(Modifier.height(28.dp))
                    Voices(m)
                }
            }
            NavBar(
                page, m.mode, { m.switchTo(it); scope.launch { scroll.animateScrollTo(0) } },
                Modifier
                    .padding(bottom = bars.calculateBottomPadding() + 12.dp)
                    .padding(horizontal = Side)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
            ) { listOf(scroll.value, wave.tick, m.voiceId, m.params, m.peaks, m.custom, m.denoise) }
            SnackbarHost(
                snack,
                Modifier.padding(bottom = bars.calculateBottomPadding() + NavHeight + 16.dp),
            ) { Snackbar(it, shape = Block) }
        }
    }
    if (tuning) TuneSheet(m) { tuning = false }
}

@Composable
private fun NoiseSwitch(m: AppModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .focusRing()
            .toggleable(m.denoise, role = Role.Switch) { m.toggleDenoise() }
            .padding(horizontal = Side, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Peredam bising", style = MaterialTheme.typography.labelLarge)
            Text(
                "Membuang suara kipas dan ruangan",
                color = LocalTones.current.muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val t = LocalTones.current
        Switch(
            m.denoise, null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = t.onMark, checkedTrackColor = t.mark,
                uncheckedThumbColor = t.muted, uncheckedTrackColor = t.ground, uncheckedBorderColor = t.muted,
            ),
        )
    }
}
