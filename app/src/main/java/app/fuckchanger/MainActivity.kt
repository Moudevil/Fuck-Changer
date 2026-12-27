package app.fuckchanger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import app.fuckchanger.ui.App

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var afterGrant: (() -> Unit)? = null

    private val askMic = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) afterGrant?.invoke()
        else model.message = "Izin mikrofon diperlukan. Aktifkan di Setelan > Aplikasi > Fuck Changer."
        afterGrant = null
    }

    private fun withMic(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            afterGrant = action
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The bottom half of the screen has the opposite brightness.
        enableEdgeToEdge(
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { !it.configuration.isNightModeActive },
        )
        window.isNavigationBarContrastEnforced = false
        setContent { App(model, ::withMic, ::startActivity) }
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** A voice note or video shared from another app. */
    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(model::importAudio)
    }

    override fun onResume() {
        super.onResume()
        model.onForeground()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.onBackground()
    }
}
