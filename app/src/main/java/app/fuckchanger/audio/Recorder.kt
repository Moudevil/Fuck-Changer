package app.fuckchanger.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import kotlin.concurrent.thread

/** Records one take into memory. */
class Recorder(private val onLevel: (Float) -> Unit, private val onDone: (ShortArray?) -> Unit) {
    @Volatile private var running = true

    fun stop() {
        running = false
    }

    @SuppressLint("MissingPermission") // The caller checks RECORD_AUDIO.
    fun start() = thread(name = "recorder") {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val min = AudioRecord.getMinBufferSize(
            Engine.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, Engine.RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, Engine.RATE / 5),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            onDone(null)
            return@thread
        }
        val blocks = ArrayList<ShortArray>()
        var total = 0
        try {
            rec.startRecording()
            while (running && total < MAX_SECONDS * Engine.RATE) {
                val b = ShortArray(960)
                val n = rec.read(b, 0, b.size)
                if (n <= 0) break
                blocks += if (n == b.size) b else b.copyOf(n)
                total += n
                onLevel(peak(b, n))
            }
        } catch (_: IllegalStateException) {
            // The mic was taken away; keep whatever was captured.
        } finally {
            rec.release()
        }
        val out = ShortArray(total)
        var at = 0
        for (b in blocks) {
            b.copyInto(out, at)
            at += b.size
        }
        onDone(out.takeIf { it.isNotEmpty() })
    }

    companion object {
        const val MAX_SECONDS = 300
    }
}
