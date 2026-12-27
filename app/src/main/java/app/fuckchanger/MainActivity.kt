package app.fuckchanger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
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
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        setContent { App(model, ::withMic, ::startActivity) }
    }

    override fun onResume() {
        super.onResume()
        model.refreshMic()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.onBackground()
    }
}
