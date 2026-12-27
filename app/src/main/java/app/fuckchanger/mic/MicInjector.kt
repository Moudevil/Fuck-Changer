package app.fuckchanger.mic

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.media.MediaRecorder.AudioSource
import android.os.Looper
import android.os.Process
import android.util.Log
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.peak
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Replaces the microphone other apps hear with the changed voice.
 *
 * Runs in the Shizuku process as the shell user, which holds
 * MODIFY_AUDIO_ROUTING. It registers an audio policy that sends every
 * recording, except the shell's own, to a loopback that we feed. The classes
 * are hidden system API, hence the reflection; they were checked against the
 * Android 13 and 14 sources.
 */
@SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "MissingPermission")
class MicInjector(private val context: Context) {
    private val policy = AtomicReference<Any?>()
    private var worker: Thread? = null
    private var watcher: Thread? = null
    private var engine: Engine? = null

    @Volatile private var running = false
    @Volatile private var ourSession = 0
    @Volatile var level = 0f
        private set
    @Volatile var error: String? = null
        private set

    val isRunning get() = running

    /** What the microphone itself delivers, before the engine. */
    @Volatile var inputLevel = 0f
        private set

    /** Length of the current run of exact zeros from the microphone, in samples. */
    @Volatile private var zeros = 0

    val routeName get() = route.name
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Stands in for the mic in tests: fills the block and returns its length. */
    var testSource: ((ShortArray) -> Int)? = null

    @Synchronized
    fun start(params: FloatArray, speakerHz: Float = 0f) {
        stop()
        error = null
        try {
            val sink = register()
            val eng = Engine(Engine.RATE, params, speakerHz)
            engine = eng
            running = true
            route = Route.NORMAL
            directWorks = true
            wait = 0
            worker = thread(name = "virtual-mic") { pump(eng, sink) }
            if (testSource == null) watcher = thread(name = "virtual-mic-route") { watch() }
        } catch (e: Throwable) {
            unregister()
            throw if (e is InvocationTargetException) e.targetException else e
        }
    }

    @Synchronized
    fun stop() {
        running = false
        watcher?.interrupt()
        watcher?.join()
        watcher = null
        worker?.join()
        worker = null
        engine?.close()
        engine = null
        unregister()
        level = 0f
    }

    @Synchronized
    fun set(params: FloatArray) {
        engine?.set(params)
    }

    private fun register(): AudioTrack {
        val pkg = "android.media.audiopolicy"
        val ruleClass = Class.forName("$pkg.AudioMixingRule")
        val ruleBuilder = Class.forName("$pkg.AudioMixingRule\$Builder")
        val rule = ruleBuilder.getConstructor().newInstance().let { b ->
            val int = Int::class.javaPrimitiveType
            ruleBuilder.getMethod("setTargetMixRole", int)
                .invoke(b, ruleClass.getField("MIX_ROLE_INJECTOR").getInt(null))
            // One exclusion and nothing else. Android 13 ORs the rules and 14
            // ANDs them, so a second rule would mean different things on each.
            ruleBuilder.getMethod("excludeMixRule", int, Any::class.java)
                .invoke(b, ruleClass.getField("RULE_MATCH_UID").getInt(null), Process.myUid())
            ruleBuilder.getMethod("build").invoke(b)
        }

        val mixClass = Class.forName("$pkg.AudioMix")
        val mixBuilder = Class.forName("$pkg.AudioMix\$Builder")
        val format = AudioFormat.Builder()
            .setSampleRate(Engine.RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val mix = mixBuilder.getConstructor(ruleClass).newInstance(rule).let { b ->
            mixBuilder.getMethod("setFormat", AudioFormat::class.java).invoke(b, format)
            mixBuilder.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
                .invoke(b, mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
            mixBuilder.getMethod("build").invoke(b)
        }

        val policyClass = Class.forName("$pkg.AudioPolicy")
        val policyBuilder = Class.forName("$pkg.AudioPolicy\$Builder")
        val p = policyBuilder.getConstructor(Context::class.java).newInstance(context).let { b ->
            policyBuilder.getMethod("addMix", mixClass).invoke(b, mix)
            policyBuilder.getMethod("setLooper", Looper::class.java).invoke(b, Looper.getMainLooper())
            policyBuilder.getMethod("build").invoke(b)
        }
        val result = AudioManager::class.java
            .getDeclaredMethod("registerAudioPolicyStatic", policyClass)
            .apply { isAccessible = true }
            .invoke(null, p) as Int
        check(result == 0) { "Android menolak audio policy (kode $result)" }
        policy.set(p)

        val track = policyClass.getMethod("createAudioTrackSource", mixClass).invoke(p, mix) as AudioTrack?
        checkNotNull(track) { "jalur injeksi tidak bisa dibuat" }
        check(track.state == AudioTrack.STATE_INITIALIZED) { "jalur injeksi tidak siap" }
        return track
    }

    private fun unregister() {
        val p = policy.getAndSet(null) ?: return
        try {
            AudioManager::class.java
                .getDeclaredMethod("unregisterAudioPolicyAsyncStatic", p.javaClass)
                .apply { isAccessible = true }
                .invoke(null, p)
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "unregister", e)
        }
    }

    /**
     * Android lets only one ordinary recorder run at a time and mutes the rest.
     *
     * [NORMAL] is enough next to calls, whose recording is marked private, and
     * brings echo cancelling. [DIRECT] is for everything else (live streaming,
     * voice notes, screen recorders): the "voice uplink" source does not take
     * part in that contest, and as the shell user we may use it and point it at
     * the real microphone.
     */
    private enum class Route { NORMAL, DIRECT }

    @Volatile private var route = Route.NORMAL
    /** Cleared when [Route.DIRECT] failed; then it is only tried when there is nothing to lose. */
    @Volatile private var directWorks = true
    /** Rounds of [watch] to stay on the normal route after a failure. */
    @Volatile private var wait = 0
    @Volatile private var directSources = intArrayOf(AudioSource.VOICE_UPLINK, AudioSource.VOICE_CALL)

    private fun openMic(route: Route): AudioRecord {
        val sources = when (route) {
            Route.NORMAL -> intArrayOf(AudioSource.VOICE_COMMUNICATION, AudioSource.MIC)
            Route.DIRECT -> directSources
        }
        val format = AudioFormat.Builder()
            .setSampleRate(Engine.RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val min = AudioRecord.getMinBufferSize(
            Engine.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        var last: Exception? = null
        for (source in sources) {
            try {
                if (route == Route.DIRECT) pointAtMic(source)
                val b = AudioRecord.Builder()
                    .setContext(context)
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(min, Engine.RATE / 12 * 2))
                // The private slot belongs to the call app; taking it would
                // mute the call.
                if (route == Route.NORMAL) b.setPrivacySensitive(false)
                val rec = b.build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    rec.startRecording()
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) return rec
                }
                rec.release()
            } catch (e: Exception) {
                last = e
            }
        }
        throw IllegalStateException("mic tidak bisa dibuka", last)
    }

    /** Uplink normally means the modem's side of a phone call; aim it at the mic. */
    private fun pointAtMic(source: Int) {
        val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val mic = MIC_TYPES.firstNotNullOfOrNull { t -> inputs.firstOrNull { it.type == t } } ?: return
        val attr = Class.forName("android.media.AudioDeviceAttributes")
        val target = attr.getConstructor(AudioDeviceInfo::class.java).newInstance(mic)
        AudioManager::class.java
            .getMethod("setPreferredDeviceForCapturePreset", Int::class.javaPrimitiveType, attr)
            .invoke(audio, source, target)
    }

    private fun unpointMic() {
        for (source in intArrayOf(AudioSource.VOICE_UPLINK, AudioSource.VOICE_CALL)) try {
            AudioManager::class.java
                .getMethod("clearPreferredDevicesForCapturePreset", Int::class.javaPrimitiveType)
                .invoke(audio, source)
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "clear preset", e)
        }
    }

    /** Picks the route from who else is recording. Runs beside the audio thread. */
    private fun watch() {
        var idle = 0
        try {
            while (running) {
                val all = activeRecordings()
                val others = all.filter { it.clientAudioSessionId != ourSession && it.clientAudioSource != HOTWORD }
                val muted = all.any { it.clientAudioSessionId == ourSession && it.isClientSilenced }
                val contested = others.any { it.clientAudioSource !in PRIVATE_SOURCES }
                idle = if (others.isEmpty()) idle + 1 else 0
                if (wait > 0) wait--
                when {
                    // A working microphone always has some noise.
                    route == Route.DIRECT && zeros > 3 * Engine.RATE -> {
                        Log.w(TAG, "direct route is silent, source ${directSources[0]}")
                        directSources = directSources.reversedArray()
                        directWorks = false
                        route = Route.NORMAL
                        zeros = 0
                        wait = RETRY
                    }
                    route == Route.NORMAL && wait == 0 && (muted || contested && directWorks) -> route = Route.DIRECT
                    // Back to the echo-cancelled mic once nobody is listening.
                    route == Route.DIRECT && idle >= 8 -> route = Route.NORMAL
                }
                Thread.sleep(250)
            }
        } catch (_: InterruptedException) {
            // Stopped.
        } catch (e: Exception) {
            // The voice keeps running on the route it has.
            Log.w(TAG, "watch", e)
        }
    }

    private fun pump(engine: Engine, sink: AudioTrack) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var mic: AudioRecord? = null
        var open: Route? = null
        try {
            sink.play()
            val test = testSource
            val mono = ShortArray(480)
            val stereo = ShortArray(960)
            while (running) {
                var want = route
                if (test == null && open != want) {
                    mic?.release()
                    mic = null
                    mic = try {
                        openMic(want)
                    } catch (e: IllegalStateException) {
                        if (want == Route.NORMAL) throw e
                        Log.w(TAG, "direct route refused", e)
                        directWorks = false
                        wait = RETRY
                        want = Route.NORMAL
                        route = want
                        openMic(want)
                    }
                    ourSession = mic.audioSessionId
                    open = want
                    zeros = 0
                    Log.i(TAG, "route=$want")
                }
                val n = test?.invoke(mono) ?: mic!!.read(mono, 0, mono.size)
                check(n > 0) { "mic terputus ($n)" }
                inputLevel = peak(mono, n)
                zeros = if (inputLevel == 0f) zeros + n else 0
                engine.process(mono, n)
                level = peak(mono, n)
                for (i in 0 until n) {
                    stereo[2 * i] = mono[i]
                    stereo[2 * i + 1] = mono[i]
                }
                val w = sink.write(stereo, 0, n * 2)
                check(w >= 0) { "jalur injeksi terputus ($w)" }
            }
        } catch (e: Exception) {
            Log.e(TAG, "pump", e)
            error = e.message ?: e.javaClass.simpleName
            running = false
        } finally {
            // Also after a failure: a policy with nothing feeding it would
            // leave every other app recording silence.
            unregister()
            unpointMic()
            mic?.release()
            sink.release()
        }
    }

    class Client(val name: String, val changed: Boolean, val muted: Boolean)

    /** Who is recording now, and whether Android gave them our voice. */
    fun clients(): List<Client> = activeRecordings()
        .filter { it.clientAudioSessionId != ourSession && it.clientAudioSource != HOTWORD }
        .map { c ->
            Client(
                name = label(c),
                changed = c.audioDevice?.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
                muted = c.isClientSilenced,
            )
        }

    /** True when Android feeds us silence because another app holds the mic. */
    fun micMuted() = activeRecordings().any { it.clientAudioSessionId == ourSession && it.isClientSilenced }

    private fun activeRecordings(): List<AudioRecordingConfiguration> =
        audio.activeRecordingConfigurations

    private fun label(c: AudioRecordingConfiguration): String {
        val pkg = AudioRecordingConfiguration::class.java.getMethod("getClientPackageName").invoke(c) as String?
        if (pkg.isNullOrEmpty()) return "Aplikasi lain"
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private companion object {
        const val TAG = "MicInjector"
        const val RETRY = 12

        /** MediaRecorder.AudioSource.HOTWORD: the assistant listening for its name. */
        const val HOTWORD = 1999

        /** These record "privately" by default, which leaves our mic alone. */
        val PRIVATE_SOURCES = setOf(AudioSource.VOICE_COMMUNICATION, AudioSource.CAMCORDER)

        val MIC_TYPES = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
        )
    }
}
