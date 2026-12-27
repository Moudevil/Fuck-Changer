package app.fuckchanger.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import kotlin.concurrent.thread

/** Mic → engine → headset, so you can hear the effect on yourself. */
class LiveMonitor(
    params: FloatArray,
    speakerHz: Float,
    private val onLevel: (Float) -> Unit,
    private val onEnd: (error: String?) -> Unit,
) {
    private val engine = Engine(Engine.RATE, params, speakerHz)
    @Volatile private var running = true

    fun set(params: FloatArray) = engine.set(params)

    fun stop() {
        running = false
    }

    @SuppressLint("MissingPermission") // The caller checks RECORD_AUDIO.
    fun start() = thread(name = "live") {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var rec: AudioRecord? = null
        var out: AudioTrack? = null
        var error: String? = null
        try {
            val inMin = AudioRecord.getMinBufferSize(
                Engine.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_PERFORMANCE, Engine.RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, inMin,
            )
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "mic tidak bisa dibuka" }
            out = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(monoOut())
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            rec.startRecording()
            out.play()
            val buf = ShortArray(240)
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                check(n > 0) { "mic terputus ($n)" }
                engine.process(buf, n)
                onLevel(peak(buf, n))
                check(out.write(buf, 0, n) >= 0) { "output audio terputus" }
            }
        } catch (e: RuntimeException) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            rec?.release()
            out?.release()
            engine.close()
            onEnd(error)
        }
    }
}
