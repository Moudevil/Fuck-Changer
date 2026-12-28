package app.fuckchanger

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.RemoteException
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.fuckchanger.ai.Cloner
import app.fuckchanger.audio.Ai
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.LiveMonitor
import app.fuckchanger.audio.P
import app.fuckchanger.audio.Player
import app.fuckchanger.audio.Recorder
import app.fuckchanger.audio.Voice
import app.fuckchanger.audio.readAudio
import app.fuckchanger.audio.writeM4a
import app.fuckchanger.mic.IVirtualMic
import app.fuckchanger.mic.VirtualMicClient
import app.fuckchanger.mic.VirtualMicClient.Access
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.function.BooleanSupplier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

enum class Mode(val title: String) { RECORD("Rekam"), LIVE("Live"), MIC("Mic virtual") }

class MicClient(val name: String, val changed: Boolean, val muted: Boolean)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ui", 0)
    private val takeFile = File(app.filesDir, "last.pcm")

    var mode by mutableStateOf(Mode.entries.getOrElse(prefs.getInt("mode", 0)) { Mode.RECORD })
        private set
    private val store = CustomVoices(prefs)
    var custom by mutableStateOf(store.load())
        private set
    val voices: List<Voice> get() = aiVoices + Engine.presets + custom
    val aiVoices = loadAiVoices(app)

    /** Id of the chosen voice; it stays chosen while its sliders are moved. */
    var voiceId by mutableStateOf(prefs.getString("voice", null) ?: "cewek")
        private set
    val voice: Voice? get() = voices.firstOrNull { it.id == voiceId }
    var params by mutableStateOf(savedParams())
        private set
    val tweaked: Boolean get() = voice?.params?.contentEquals(params) != true
    var denoise by mutableStateOf(prefs.getBoolean("denoise", true))
        private set

    /** Summary of the user's own voice, from their latest recording. */
    private var myPrint: FloatArray? = savedFloats("print")
    private val myHz get() = myPrint?.firstOrNull() ?: 0f

    /** What the engine gets: the voice plus the noise setting, which belongs to the room. */
    private fun effective(p: FloatArray = params) = p.copyOf().also { it[P.DENOISE] = if (denoise) 1f else 0f }

    var level by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)

    var take by mutableStateOf<ShortArray?>(null)
        private set
    /** Outline of [take] for the screen, each value 0..1. */
    var peaks by mutableStateOf<FloatArray?>(null)
        private set
    var recording by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    /** The chosen voice is being applied to the recording. */
    var preparing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Seconds the AI still needs, 0 when it takes longer than expected, null while it is not converting. */
    var aiLeft by mutableStateOf<Int?>(null)
        private set
    private val cloner = Cloner(object : Cloner.Notes {
        override var threads
            get() = prefs.getInt("aiThreads", 0)
            set(v) = prefs.edit { putInt("aiThreads", v) }
        override var pace
            get() = prefs.getFloat("aiPace", 0.02f)
            set(v) = prefs.edit { putFloat("aiPace", v) }
    }) { name -> app.assets.open("ai/$name").use { it.readBytes() } }
    private var converted: Converted? = null
    private val converting = Mutex()
    /** The first AI voice takes longer, because the app measures how this phone works best. */
    val aiIsNew get() = prefs.getInt("aiThreads", 0) == 0
    private var visible = true
    private var recorder: Recorder? = null
    private var player: Player? = null
    private var rendering: Job? = null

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
            if (take == null && pcm != null) keep(pcm)
        }
    }

    // ---- voice ----

    private fun savedFloats(key: String): FloatArray? =
        prefs.getString(key, null)?.split(',')?.map { it.toFloatOrNull() ?: return null }?.toFloatArray()

    private fun savedParams(): FloatArray {
        val p = voice?.params ?: Engine.presets.first().params
        // Skipped after an update that changed the number of settings.
        return savedFloats("params2")?.takeIf { it.size == p.size } ?: p
    }

    fun choose(v: Voice) {
        voiceId = v.id
        apply(v.params)
        if (mode == Mode.RECORD && take != null && !recording) play()
    }

    fun tweak(change: (FloatArray) -> Unit) = apply(params.copyOf().also(change))

    fun toggleDenoise() {
        denoise = !denoise
        prefs.edit { putBoolean("denoise", denoise) }
        apply(params)
    }

    private fun apply(p: FloatArray) {
        params = p
        val e = effective(p)
        monitor?.set(e)
        if (micOn) remote { it.setParams(e) }
        prefs.edit {
            putString("voice", voiceId)
            putString("params2", p.joinToString(","))
        }
    }

    // ---- custom voices ----

    fun saveVoice(name: String, hint: String = "Racikan", p: FloatArray = params, ai: Ai? = voice?.ai) {
        val v = Voice("my-${System.currentTimeMillis()}", CUSTOM, name.trim().ifEmpty { "Suaraku" }, hint, p, ai)
        custom = custom + v
        store.save(custom)
        choose(v)
    }

    fun deleteVoice(v: Voice) {
        custom = custom.filter { it.id != v.id }
        store.save(custom)
        if (voiceId == v.id) choose(Engine.presets.first())
    }

    /** Makes a voice that sounds like the person in [uri]. */
    fun imitate(uri: Uri) = working("Gagal membaca contoh") {
        val app = getApplication<Application>()
        val pcm = withContext(Dispatchers.Default) { readAudio(app, uri, 60) }
        val print = withContext(Dispatchers.Default) { Engine.voicePrint(Engine.RATE, pcm) }
        val mark = cloner.identify(pcm)
        if (print == null || mark == null) {
            message = "Suara orangnya kurang jelas. Pakai contoh 5 detik atau lebih, tanpa musik."
            return@working
        }
        // Without AI only the pitch and colour can follow, and the colour needs a recording of the user.
        val p = myPrint?.let { Engine.matchVoice(it, print) }
            ?: CustomVoices.NEUTRAL.copyOf().also { it[P.TARGET_HZ] = print[0] }
        saveVoice(nameOf(uri), "Tiruan AI, ${print[0].toInt()} Hz", p, Ai(mark, p))
    }

    private fun nameOf(uri: Uri): String {
        val name = getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        return name?.substringBeforeLast('.')?.take(18) ?: "Contoh"
    }

    /** Brings in a sound from another app or file, to be changed like a recording. */
    fun importAudio(uri: Uri) = working("Gagal membuka audio") {
        val app = getApplication<Application>()
        val pcm = withContext(Dispatchers.Default) { readAudio(app, uri, Recorder.MAX_SECONDS) }
        recorder?.stop()
        switchTo(Mode.RECORD)
        keep(pcm)
        withContext(Dispatchers.IO) { saveTake(pcm) }
        play()
    }

    private fun working(failure: String, block: suspend () -> Unit) {
        if (busy) {
            message = "Masih memproses yang sebelumnya. Coba lagi sebentar."
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message = "$failure: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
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
        visible = false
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
        rendering?.cancel()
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
                        keep(pcm)
                        viewModelScope.launch(Dispatchers.IO) { saveTake(pcm) }
                        viewModelScope.launch(Dispatchers.Default) { learnMyVoice(pcm) }
                        play()
                    }
                }
            },
        ).also { it.start() }
    }

    private fun keep(pcm: ShortArray) {
        take = pcm
        viewModelScope.launch {
            val p = withContext(Dispatchers.Default) { outline(pcm) }
            if (take === pcm) peaks = p
        }
    }

    private fun outline(pcm: ShortArray): FloatArray {
        val n = minOf(200, pcm.size)
        val top = FloatArray(n) { i ->
            var m = 0
            for (k in (i.toLong() * pcm.size / n).toInt() until ((i + 1L) * pcm.size / n).toInt()) {
                m = maxOf(m, abs(pcm[k].toInt()))
            }
            m.toFloat()
        }
        // The floor keeps a nearly silent take looking silent.
        val loudest = top.max().coerceAtLeast(3000f)
        return FloatArray(n) { (top[it] / loudest).pow(0.8f) }
    }

    fun playedPart(): Float = player?.part ?: 0f

    private fun learnMyVoice(pcm: ShortArray) {
        val print = Engine.voicePrint(Engine.RATE, pcm) ?: return
        myPrint = print
        prefs.edit { putString("print", print.joinToString(",")) }
    }

    /**
     * [pcm] in the chosen voice. An AI voice takes three steps: the engine
     * brings the pitch to the person, the AI gives it their sound, and the
     * engine adds what the user changed on top.
     */
    private suspend fun changed(pcm: ShortArray): ShortArray? = withContext(Dispatchers.Default) {
        val p = params
        val wanted = BooleanSupplier { isActive }
        val ai = voice?.ai ?: return@withContext Engine.render(Engine.RATE, effective(p), pcm, wanted)
        val first = CustomVoices.NEUTRAL.copyOf()
        val rest = CustomVoices.NEUTRAL.copyOf()
        for (i in p.indices) if (i in PITCHES) first[i] = p[i] else rest[i] += p[i] - ai.base[i]
        first[P.LEVEL] = ai.base[P.LEVEL]
        val before = effective(first)

        // Saving while it still converts waits here and then takes the same result.
        val done = converting.withLock {
            converted?.takeIf { it.of(pcm, before, ai) }?.let { return@withLock it }
            val ready = Engine.render(Engine.RATE, before, pcm, wanted) ?: return@withLock null
            val out = coroutineScope {
                val clock = launch {
                    while (true) {
                        delay(1000)
                        aiLeft = aiLeft?.let { maxOf(it - 1, 0) }
                    }
                }
                try {
                    cloner.convert(ready, ai.mark) { aiLeft = it }
                } finally {
                    clock.cancel()
                    aiLeft = null
                }
            } ?: return@withLock null
            Converted(pcm, before, ai.mark, out).also { converted = it }
        } ?: return@withContext null
        if (rest.contentEquals(CustomVoices.NEUTRAL)) done.out else Engine.render(Engine.RATE, rest, done.out, wanted)
    }

    /** The last AI result, because playing, saving and sharing all need it. */
    private class Converted(val pcm: ShortArray, val before: FloatArray, val mark: FloatArray, val out: ShortArray) {
        fun of(pcm: ShortArray, before: FloatArray, ai: Ai) =
            this.pcm === pcm && this.before.contentEquals(before) && mark.contentEquals(ai.mark)
    }

    fun play() {
        val pcm = take ?: return
        val p = params
        player?.stop()
        player = null
        playing = false
        preparing = true
        rendering?.cancel()
        lateinit var job: Job
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val out = try {
                changed(pcm)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message = "Suara gagal diproses: ${e.message ?: e.javaClass.simpleName}"
                null
            } finally {
                if (rendering === job) preparing = false
            }
            if (out == null) {
                if (voice?.ai != null && message == null) message = "AI butuh rekaman yang ada suaranya, minimal 1 detik."
                return@launch
            }
            if (recording || !visible || mode != Mode.RECORD || p !== params) return@launch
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
        rendering = job
        job.start()
    }

    fun stopPlaying() {
        player?.stop()
    }

    private suspend fun export(dir: File): File? = withContext(Dispatchers.Default) {
        val out = checkNotNull(changed(take ?: return@withContext null)) { "tidak ada suara di rekaman" }
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        File(dir, "suara-$stamp.m4a").also { writeM4a(out, it) }
    }

    private fun exporting(block: suspend (File) -> Unit) = working("Gagal membuat file") {
        val dir = File(getApplication<Application>().cacheDir, "share")
        withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() } }
        export(dir)?.let { block(it) }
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
            effective(),
            myHz,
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

    fun onForeground() {
        visible = true
        refreshMic()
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
        val p = effective()
        val hz = myHz
        if (micOn) {
            remote {
                it.stop()
                ui { micOn = false; level = 0f; micClients = emptyList() }
            }
        } else {
            remote {
                val err = it.start(p, hz)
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
        val PITCHES = setOf(P.TARGET_HZ, P.RANGE, P.PITCH)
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
