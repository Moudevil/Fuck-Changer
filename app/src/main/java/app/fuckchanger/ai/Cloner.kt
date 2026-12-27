package app.fuckchanger.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import app.fuckchanger.audio.Engine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Gives a recording the voice of another person, on the phone itself. The words
 * and timing stay the same.
 *
 * The model is OpenVoice V2's tone colour converter (MIT, see licenses/). It
 * needs more than a second of work per second of sound on a phone, so it is
 * only used on finished recordings.
 *
 * @param read gives a model file by name.
 */
class Cloner(private val notes: Notes, private val read: (String) -> ByteArray) {
    /** What was learned about this phone, kept between runs. */
    interface Notes {
        /** Best number of threads, 0 when not known yet. */
        var threads: Int
        /** Seconds of work per row, so the countdown is right from the first piece. */
        var pace: Float
    }

    private val env by lazy { OrtEnvironment.getEnvironment() }
    private var converter: OrtSession? = null

    /** The 256 numbers that stand for a voice, or null without enough speech. */
    suspend fun identify(pcm: ShortArray): FloatArray? = withContext(Dispatchers.Default) {
        mark(speechOnly(Engine.resample(pcm, Engine.RATE, RATE) ?: return@withContext null))
    }

    /**
     * Speaks [pcm] with the voice [to]. [left] hears how many seconds it still
     * needs. Cancelling stops the model at once. One call at a time.
     */
    suspend fun convert(pcm: ShortArray, to: FloatArray, left: (Int) -> Unit): ShortArray? =
        withContext(Dispatchers.Default) {
            val x = Engine.resample(pcm, Engine.RATE, RATE) ?: return@withContext null
            val from = mark(speechOnly(x)) ?: return@withContext null
            val spec = Engine.spectrogram(x) ?: return@withContext null
            val rows = spec.size / BINS
            val model = converter ?: open("converter", bestThreads()).also { converter = it }

            // One noise for the whole recording, so the pieces fit together.
            val random = Random(0)
            val noise = FloatArray(rows * CHANNELS) { random.nextGaussian().toFloat() }
            val out = ShortArray(rows * HOP)
            var at = 0
            while (at < rows) {
                ensureActive()
                left(ceil((rows - at) * notes.pace).toInt())
                val end = minOf(at + STEP, rows)
                // The model looks this far around each row; with it, the cuts are not audible.
                val a = maxOf(at - AROUND, 0)
                val b = minOf(end + AROUND, rows)
                val began = System.nanoTime()
                val wav = run(model, spec, noise, a, b, from, to)
                notes.pace = (System.nanoTime() - began) / 1e9f / (b - a)
                for (i in 0 until (end - at) * HOP) {
                    out[at * HOP + i] = (wav[(at - a) * HOP + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                at = end
            }
            Engine.resample(out, RATE, Engine.RATE)?.copyOf(pcm.size)
        }

    private suspend fun run(
        model: OrtSession, spec: FloatArray, noise: FloatArray, a: Int, b: Int, from: FloatArray, to: FloatArray,
    ): FloatArray {
        val n = (b - a).toLong()
        val feeds = mapOf(
            "spec" to tensor(columns(spec, BINS, a, b), 1, BINS.toLong(), n),
            "noise" to tensor(columns(noise, CHANNELS, a, b), 1, CHANNELS.toLong(), n),
            "src_se" to tensor(buffer(from.size).put(from), 1, from.size.toLong(), 1),
            "tgt_se" to tensor(buffer(to.size).put(to), 1, to.size.toLong(), 1),
        )
        try {
            return OrtSession.RunOptions().use { options ->
                coroutineScope {
                    val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            options.setTerminate(true)
                        }
                    }
                    try {
                        model.run(feeds, options).use { floats(it.get(0) as OnnxTensor) }
                    } catch (e: OrtException) {
                        ensureActive() // a stopped run also ends up here
                        throw e
                    } finally {
                        watch.cancel()
                    }
                }
            }
        } finally {
            feeds.values.forEach { it.close() }
        }
    }

    private fun mark(x: ShortArray): FloatArray? {
        if (x.size < RATE) return null
        val spec = Engine.spectrogram(x.copyOf(minOf(x.size, 30 * RATE))) ?: return null
        val rows = spec.size / BINS
        return open("ref_encoder", 2).use { s ->
            tensor(buffer(spec.size).put(spec), 1, rows.toLong(), BINS.toLong()).use { t ->
                s.run(mapOf("spec" to t)).use { floats(it.get(0) as OnnxTensor) }
            }
        }
    }

    /** Drops pauses, which say nothing about a voice. Nothing is left of a silent recording. */
    private fun speechOnly(x: ShortArray): ShortArray {
        val block = RATE / 50
        val loud = FloatArray(x.size / block) { i ->
            var sum = 0.0
            for (k in i * block until (i + 1) * block) sum += x[k].toDouble() * x[k]
            sqrt(sum / block).toFloat()
        }
        if (loud.isEmpty()) return x
        val limit = maxOf(loud.sorted()[loud.size * 95 / 100] * 0.06f, 40f)
        val out = ShortArray(x.size)
        var n = 0
        for (i in loud.indices) if (loud[i] > limit) {
            x.copyInto(out, n, i * block, (i + 1) * block)
            n += block
        }
        return out.copyOf(n)
    }

    private fun open(name: String, threads: Int): OrtSession =
        OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(threads)
            // Unpack the 8-bit weights once while loading instead of on every run.
            o.addConfigEntry("session.disable_quant_qdq", "1")
            env.createSession(read("$name.onnx"), o)
        }

    /** Fast and slow cores differ per phone, so the first use tries what works best. */
    private suspend fun bestThreads(): Int {
        if (notes.threads > 0) return notes.threads
        val rows = 96
        val spec = FloatArray(rows * BINS) { 0.1f }
        val noise = FloatArray(rows * CHANNELS)
        val voice = FloatArray(256)
        val options = listOf(2, 4, 6, 8).filter { it <= Runtime.getRuntime().availableProcessors() }.ifEmpty { listOf(1) }
        val times = options.map { n ->
            open("converter", n).use { s ->
                run(s, spec, noise, 0, 32, voice, voice)
                val began = System.nanoTime()
                run(s, spec, noise, 0, rows, voice, voice)
                System.nanoTime() - began
            }
        }
        val best = times.indices.minBy { times[it] }
        notes.pace = times[best] / 1e9f / rows
        notes.threads = options[best]
        return options[best]
    }

    private fun tensor(b: FloatBuffer, vararg shape: Long) = OnnxTensor.createTensor(env, b.apply { rewind() }, shape)

    private fun floats(t: OnnxTensor) = t.floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }

    private fun buffer(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /** Rows [a] until [b] of a table with [width] columns, turned on its side as the model wants it. */
    private fun columns(x: FloatArray, width: Int, a: Int, b: Int): FloatBuffer {
        val out = buffer(width * (b - a))
        for (c in 0 until width) for (r in a until b) out.put(x[r * width + c])
        return out
    }

    private companion object {
        const val RATE = 22_050
        const val HOP = 256
        const val BINS = 513
        const val CHANNELS = 192
        const val STEP = 480
        const val AROUND = 80
    }
}
