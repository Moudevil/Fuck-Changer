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
import android.media.MediaRecorder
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
    private var engine: Engine? = null

    @Volatile private var running = false
    @Volatile private var ourSession = 0
    @Volatile var level = 0f
        private set
    @Volatile var error: String? = null
        private set

    val isRunning get() = running

    /** Stands in for the mic in tests: fills the block and returns its length. */
    var testSource: ((ShortArray) -> Int)? = null

    @Synchronized
    fun start(params: FloatArray) {
        stop()
        error = null
        try {
            val sink = register()
            val eng = Engine(Engine.RATE, params)
            engine = eng
            running = true
            worker = thread(name = "virtual-mic") { pump(eng, sink) }
        } catch (e: Throwable) {
            unregister()
            throw if (e is InvocationTargetException) e.targetException else e
        }
    }

    @Synchronized
    fun stop() {
        running = false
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

    private fun openMic(): AudioRecord {
        val format = AudioFormat.Builder()
            .setSampleRate(Engine.RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val min = AudioRecord.getMinBufferSize(
            Engine.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        // VOICE_COMMUNICATION brings echo cancelling, needed on loudspeaker.
        val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
        var last: Exception? = null
        for (source in sources) {
            try {
                val rec = AudioRecord.Builder()
                    .setContext(context)
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(min, Engine.RATE / 12 * 2))
                    // Only one app at a time may record "privately". The call
                    // app needs that slot, otherwise Android mutes one of us.
                    .setPrivacySensitive(false)
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            } catch (e: Exception) {
                last = e
            }
        }
        throw IllegalStateException("mic tidak bisa dibuka", last)
    }

    private fun pump(engine: Engine, sink: AudioTrack) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var mic: AudioRecord? = null
        try {
            val test = testSource
            if (test == null) {
                mic = openMic()
                ourSession = mic.audioSessionId
                mic.startRecording()
            }
            sink.play()
            val mono = ShortArray(480)
            val stereo = ShortArray(960)
            while (running) {
                val n = test?.invoke(mono) ?: mic!!.read(mono, 0, mono.size)
                check(n > 0) { "mic terputus ($n)" }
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
            mic?.release()
            sink.release()
        }
    }

    class Client(val name: String, val changed: Boolean, val muted: Boolean)

    /** Who is recording now, and whether Android gave them our voice. */
    fun clients(): List<Client> = activeRecordings()
        .filter { it.clientAudioSessionId != ourSession }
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
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations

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
    }
}
