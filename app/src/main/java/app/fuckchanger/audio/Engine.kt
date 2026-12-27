package app.fuckchanger.audio

/** The Rust voice engine (`jni/src/lib.rs`). Mono 16-bit PCM in and out. */
class Engine(sampleRate: Int, params: FloatArray) : AutoCloseable {
    private var handle = create(sampleRate, params)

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

        val presets: List<Preset> by lazy {
            presetNames().lines().mapIndexed { i, line ->
                val (id, name) = line.split('|')
                Preset(id, name, presetParams(i))
            }
        }

        @JvmStatic external fun create(sampleRate: Int, params: FloatArray): Long
        @JvmStatic external fun destroy(handle: Long)
        @JvmStatic external fun setParams(handle: Long, params: FloatArray)
        @JvmStatic external fun process(handle: Long, buf: ShortArray, n: Int)
        @JvmStatic external fun detectedHz(handle: Long): Float
        @JvmStatic external fun render(sampleRate: Int, params: FloatArray, pcm: ShortArray): ShortArray?
        @JvmStatic external fun presetNames(): String
        @JvmStatic external fun presetParams(index: Int): FloatArray
    }
}

class Preset(val id: String, val name: String, val params: FloatArray)

/** Positions in the parameter array; the order matches `Params` in Rust. */
object P {
    const val PITCH = 0
    const val FORMANT = 1
    const val ROBOT_HZ = 2
    const val WHISPER = 3
    const val DRIVE = 8
    const val CHORUS = 9
    const val ECHO_MS = 10
    const val ECHO_MIX = 11
    const val REVERB = 12
    const val GAIN = 14
}

/** Peak of a block as 0..1. */
fun peak(buf: ShortArray, n: Int): Float {
    var m = 0
    for (i in 0 until n) m = maxOf(m, kotlin.math.abs(buf[i].toInt()))
    return m / 32768f
}
