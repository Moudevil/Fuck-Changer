package app.fuckchanger.audio

import java.util.function.BooleanSupplier

/** The Rust voice engine (`jni/src/lib.rs`). Mono 16-bit PCM in and out. */
class Engine(sampleRate: Int, params: FloatArray, speakerHz: Float = 0f) : AutoCloseable {
    private var handle = create(sampleRate, params)

    init {
        // A starting point only; the engine keeps following the speaker.
        if (speakerHz > 0f) assumeSpeaker(handle, speakerHz, false)
    }

    /** Safe to call while another thread is in [process]. */
    @Synchronized
    fun set(params: FloatArray) {
        if (handle != 0L) setParams(handle, params)
    }

    fun process(buf: ShortArray, n: Int) = process(handle, buf, n)

    val hz: Float get() = detectedHz(handle)

    /** Only call this once the audio thread has stopped using the engine. */
    @Synchronized
    override fun close() {
        if (handle != 0L) destroy(handle)
        handle = 0
    }

    companion object {
        const val RATE = 48_000

        init {
            System.loadLibrary("changer")
        }

        val presets: List<Voice> by lazy {
            presetNames().lines().mapIndexed { i, line ->
                val (id, group, name, hint) = line.split('|')
                Voice(id, group, name, hint, presetParams(i))
            }
        }

        val names: List<String> by lazy { paramNames().lines() }

        @JvmStatic external fun create(sampleRate: Int, params: FloatArray): Long
        @JvmStatic external fun destroy(handle: Long)
        @JvmStatic external fun setParams(handle: Long, params: FloatArray)
        @JvmStatic external fun assumeSpeaker(handle: Long, hz: Float, lock: Boolean)
        @JvmStatic external fun process(handle: Long, buf: ShortArray, n: Int)
        @JvmStatic external fun detectedHz(handle: Long): Float
        /** Null when it fails, or as soon as it is no longer [wanted]. */
        @JvmStatic external fun render(sampleRate: Int, params: FloatArray, pcm: ShortArray, wanted: BooleanSupplier): ShortArray?
        @JvmStatic external fun resample(pcm: ShortArray, from: Int, to: Int): ShortArray?

        /** Rows of 513 magnitudes for the AI voice model, from 22.05 kHz audio. */
        @JvmStatic external fun spectrogram(pcm: ShortArray): FloatArray?

        /** Summary of a voice; the first value is its usual pitch in Hz. */
        @JvmStatic external fun voicePrint(sampleRate: Int, pcm: ShortArray): FloatArray?
        @JvmStatic external fun matchVoice(from: FloatArray, to: FloatArray): FloatArray?
        @JvmStatic external fun paramNames(): String
        @JvmStatic external fun presetNames(): String
        @JvmStatic external fun presetParams(index: Int): FloatArray
    }
}

class Voice(
    val id: String,
    val group: String,
    val name: String,
    val hint: String,
    val params: FloatArray,
    val ai: Ai? = null,
)

/**
 * How the AI recognises a voice.
 * @property mark 256 numbers that describe the sound of the person.
 * @property base the settings that imitate the same voice without AI. The AI
 *   replaces these, so only changes made on top of them are applied after it.
 */
class Ai(val mark: FloatArray, val base: FloatArray)

/** Positions in the parameter array, looked up by their Rust names. */
object P {
    val PITCH = at("pitch")
    val FORMANT = at("formant")
    val TARGET_HZ = at("target_hz")
    val RANGE = at("range")
    val BREATH = at("breath")
    val ROBOT_HZ = at("robot_hz")
    val WHISPER = at("whisper")
    val DRIVE = at("drive")
    val CHORUS = at("chorus")
    val ECHO_MS = at("echo_ms")
    val ECHO_MIX = at("echo_mix")
    val REVERB = at("reverb_mix")
    val LEVEL = at("level")
    val DENOISE = at("denoise")
    val GAIN = at("gain_db")
    val GROWL = at("growl")
    val VIBRATO = at("vibrato")
    val HELMET = at("helmet")
    val EQ = at("eq0")

    private fun at(name: String) = Engine.names.indexOf(name).also { check(it >= 0) { name } }
}

/** Peak of a block as 0..1. */
fun peak(buf: ShortArray, n: Int): Float {
    var m = 0
    for (i in 0 until n) m = maxOf(m, kotlin.math.abs(buf[i].toInt()))
    return m / 32768f
}
