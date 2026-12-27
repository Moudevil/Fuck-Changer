package app.fuckchanger

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.RemoteException
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.LiveMonitor
import app.fuckchanger.audio.Player
import app.fuckchanger.audio.Recorder
import app.fuckchanger.audio.writeM4a
import app.fuckchanger.mic.IVirtualMic
import app.fuckchanger.mic.VirtualMicClient
import app.fuckchanger.mic.VirtualMicClient.Access
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Mode(val title: String) { RECORD("Rekam"), LIVE("Live"), MIC("Mic virtual") }

class MicClient(val name: String, val changed: Boolean, val muted: Boolean)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ui", 0)
    private val takeFile = File(app.filesDir, "last.pcm")

    var mode by mutableStateOf(Mode.entries.getOrElse(prefs.getInt("mode", 0)) { Mode.RECORD })
        private set
    /** Id of the chosen preset, or null once a slider has been moved. */
    var preset by mutableStateOf(prefs.getString("preset", "cewek"))
        private set
    var params by mutableStateOf(savedParams())
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)

    var take by mutableStateOf<ShortArray?>(null)
        private set
    var recording by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    private var recorder: Recorder? = null
    private var player: Player? = null

    var live by mutableStateOf(false)
        private set
    private var monitor: LiveMonitor? = null

    var micAccess by mutableStateOf(Access.NOT_RUNNING)
        private set
    var micConnected by mutableStateOf(false)
        private set
    var micOn by mutableStateOf(false)
        private set
    var micMuted by mutableStateOf(false)
        private set
    var micClients by mutableStateOf(emptyList<MicClient>())
        private set
    private val mic = VirtualMicClient(app) { viewModelScope.launch { refreshMic() } }

    init {
        viewModelScope.launch {
            val pcm = withContext(Dispatchers.IO) { loadTake() }
            if (take == null) take = pcm
        }
    }

    // ---- voice ----

    private fun savedParams(): FloatArray {
        val s = prefs.getString("params", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
        val fallback = Engine.presets.first { it.id == "cewek" }.params
        return s?.takeIf { it.size == fallback.size }?.toFloatArray() ?: fallback
    }

    fun choose(id: String) {
        preset = id
        apply(Engine.presets.first { it.id == id }.params)
        if (mode == Mode.RECORD && take != null && !recording) play()
    }

    fun tweak(index: Int, value: Float) {
        preset = null
        apply(params.copyOf().also { it[index] = value })
    }

    private fun apply(p: FloatArray) {
        params = p
        monitor?.set(p)
        if (micOn) remote { it.setParams(p) }
        prefs.edit {
            putString("preset", preset)
            putString("params", p.joinToString(","))
        }
    }

    fun switchTo(m: Mode) {
        if (m == mode) return
        recorder?.stop()
        player?.stop()
        monitor?.stop()
        mode = m
        level = 0f
        prefs.edit { putInt("mode", m.ordinal) }
        if (m == Mode.MIC) refreshMic()
    }

    /** Leaving the app frees the mic. The virtual mic keeps going on purpose. */
    fun onBackground() {
        recorder?.stop()
        player?.stop()
        monitor?.stop()
    }

    private fun ui(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main.immediate) { block() }
    }

    // ---- record, change, share ----

    fun toggleRecording() {
        recorder?.let {
            it.stop()
            return
        }
        player?.stop()
        recording = true
        recorder = Recorder(
            onLevel = { l -> ui { level = l } },
            onDone = { pcm ->
                ui {
                    recorder = null
                    recording = false
                    level = 0f
                    if (pcm == null) {
                        message = "Tidak ada suara yang terekam. Mic mungkin sedang dipakai aplikasi lain."
                    } else {
                        take = pcm
                        viewModelScope.launch(Dispatchers.IO) { saveTake(pcm) }
                        play()
                    }
                }
            },
        ).also { it.start() }
    }

    fun play() {
        val pcm = take ?: return
        val p = params
        player?.stop()
        player = null
        playing = false
        viewModelScope.launch {
            val out = withContext(Dispatchers.Default) { Engine.render(Engine.RATE, p, pcm) } ?: return@launch
            if (recording || mode != Mode.RECORD || p !== params) return@launch
            lateinit var me: Player
            me = Player(out) {
                ui {
                    if (player === me) {
                        player = null
                        playing = false
                    }
                }
            }
            player = me
            playing = true
            me.start()
        }
    }

    fun stopPlaying() {
        player?.stop()
    }

    private suspend fun export(dir: File): File? = withContext(Dispatchers.Default) {
        val out = Engine.render(Engine.RATE, params, take ?: return@withContext null) ?: return@withContext null
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        File(dir, "suara-${preset ?: "racikan"}-$stamp.m4a").also { writeM4a(out, it) }
    }

    private fun exporting(block: suspend (File) -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val dir = File(getApplication<Application>().cacheDir, "share")
                withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() } }
                export(dir)?.let { block(it) }
            } catch (e: Exception) {
                message = "Gagal membuat file: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun share(start: (Intent) -> Unit) = exporting { f ->
        val app = getApplication<Application>()
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND)
            .setType("audio/mp4")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(send, "Bagikan suara"))
    }

    fun save() = exporting { f ->
        withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val v = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/FuckChanger")
            }
            val uri = checkNotNull(cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)) { "penyimpanan menolak" }
            checkNotNull(cr.openOutputStream(uri)).use { o -> f.inputStream().use { it.copyTo(o) } }
        }
        message = "Tersimpan di Music/FuckChanger"
    }

    private fun saveTake(pcm: ShortArray) {
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        takeFile.writeBytes(b.array())
    }

    private fun loadTake(): ShortArray? {
        if (!takeFile.exists()) return null
        val b = ByteBuffer.wrap(takeFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(b.remaining()).also { b.get(it) }.takeIf { it.isNotEmpty() }
    }

    // ---- live monitor ----

    private fun headset(): AudioDeviceInfo? = getApplication<Application>()
        .getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .firstOrNull { it.type in HEADSETS }

    fun toggleLive() {
        monitor?.let {
            it.stop()
            return
        }
        val out = headset()
        if (out == null) {
            message = "Pasang headset dulu. Lewat speaker, suaranya masuk lagi ke mic dan mendenging."
            return
        }
        if (out.type in BLUETOOTH) message = "Headset Bluetooth menambah jeda. Kabel lebih enak dipakai."
        live = true
        monitor = LiveMonitor(
            params,
            onLevel = { l -> ui { level = l } },
            onEnd = { err ->
                ui {
                    monitor = null
                    live = false
                    level = 0f
                    if (err != null) message = "Live berhenti: $err"
                }
            },
        ).also { it.start() }
    }

    // ---- virtual mic ----

    private fun remote(block: (IVirtualMic) -> Unit) {
        val r = mic.remote ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block(r)
            } catch (e: Exception) {
                ui { message = "Mic virtual: ${e.message ?: e.javaClass.simpleName}" }
            }
        }
    }

    fun refreshMic() {
        micAccess = mic.access
        if (mode == Mode.MIC && micAccess == Access.READY) mic.connect()
        micConnected = mic.remote != null
        if (!micConnected) {
            micOn = false
            micClients = emptyList()
        }
    }

    fun askMicPermission() = mic.requestPermission()

    fun toggleMic() {
        val p = params
        if (micOn) {
            remote {
                it.stop()
                ui { micOn = false; level = 0f; micClients = emptyList() }
            }
        } else {
            remote {
                val err = it.start(p)
                ui { if (err == null) micOn = true else message = "HP ini menolak mic virtual: $err" }
            }
        }
    }

    /** Runs while the virtual mic tab is on screen. */
    suspend fun watchMic() {
        while (true) {
            val r = mic.remote
            if (r != null) {
                try {
                    val s = withContext(Dispatchers.IO) { r.status() }
                    val on = s.getBoolean("running")
                    if (micOn && !on) s.getString("error")?.let { message = "Mic virtual berhenti: $it" }
                    micOn = on
                    level = s.getFloat("level")
                    micMuted = s.getBoolean("micMuted")
                    val names = s.getStringArray("names").orEmpty()
                    val changed = s.getBooleanArray("changed") ?: BooleanArray(0)
                    val muted = s.getBooleanArray("muted") ?: BooleanArray(0)
                    micClients = names.mapIndexed { i, n -> MicClient(n, changed[i], muted[i]) }
                } catch (_: RemoteException) {
                    refreshMic()
                }
            }
            delay(if (micOn) 150 else 600)
        }
    }

    override fun onCleared() {
        onBackground()
        mic.close()
    }

    private companion object {
        val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        val HEADSETS = BLUETOOTH + setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
        )
    }
}
