package app.fuckchanger.debug

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Bundle
import android.os.Looper
import android.util.Log
import app.fuckchanger.audio.Engine
import app.fuckchanger.mic.MicInjector
import app.fuckchanger.mic.ShellContext
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.system.exitProcess

/**
 * End-to-end check of the virtual mic without Shizuku or a real voice.
 *
 *   adb shell CLASSPATH=$(adb shell pm path app.fuckchanger | cut -d: -f2) \
 *       app_process / app.fuckchanger.debug.InjectTest cewek 25
 *
 * (add "mic" to use the microphone) feeds a buzzing 120 Hz "voice" through the real injector as the shell user.
 * Meanwhile [ListenActivity] records like any other app. It logs what it hears
 * and keeps the audio in `Android/data/app.fuckchanger/files/heard.pcm`.
 */
object InjectTest {
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        val at = Class.forName("android.app.ActivityThread")
        val main = at.getDeclaredMethod("systemMain").invoke(null)
        val system = at.getDeclaredMethod("getSystemContext").invoke(main) as Context
        thread {
            try {
                run(system, args[0], args[1].toInt(), "mic" in args)
                exitProcess(0)
            } catch (e: Throwable) {
                println("FAILED")
                e.printStackTrace(System.out)
                exitProcess(1)
            }
        }
        Looper.loop()
    }

    private fun run(system: Context, preset: String, seconds: Int, realMic: Boolean) {
        val inj = MicInjector(ShellContext(system).also { it.installAsApplication() })
        if (!realMic) inj.testSource = Buzz()::fill
        inj.start(Engine.presets.first { it.id == preset }.params)
        println("injecting preset=$preset")
        repeat(seconds) {
            Thread.sleep(1000)
            val who = inj.clients().joinToString { "${it.name} changed=${it.changed} muted=${it.muted}" }
            println("running=${inj.isRunning} route=${inj.routeName} in=%.5f out=%.2f micMuted=${inj.micMuted()} error=${inj.error} [$who]".format(inj.inputLevel, inj.level))
        }
        inj.stop()
        println("stopped")
    }

    private class Buzz {
        private var n = 0L
        fun fill(b: ShortArray): Int {
            for (i in b.indices) {
                val t = n++ / Engine.RATE.toDouble()
                val v = (1..12).sumOf { h -> sin(2 * PI * 120 * h * t) * 0.85.pow(h) }
                b[i] = (v / 6 * 12000).toInt().toShort()
            }
            return b.size
        }
    }
}

/** Records through the public API and logs level and pitch once a second. */
class ListenActivity : Activity() {
    @Volatile private var running = true

    @SuppressLint("MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.getIntExtra("source", 7)
        thread {
            val rec = AudioRecord(
                source, Engine.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Engine.RATE,
            )
            rec.startRecording()
            // The engine doubles as an independent pitch meter here.
            val file = File(getExternalFilesDir(null), "heard.pcm").outputStream().buffered()
            Engine(Engine.RATE, Engine.presets[0].params).use { meter ->
                val b = ShortArray(960)
                var sum = 0.0
                var count = 0
                while (running) {
                    val n = rec.read(b, 0, b.size)
                    if (n <= 0) break
                    for (i in 0 until n) sum += b[i].toDouble() * b[i]
                    for (i in 0 until n) {
                        file.write(b[i].toInt())
                        file.write(b[i].toInt() shr 8)
                    }
                    count += n
                    meter.process(b, n)
                    if (count >= Engine.RATE) {
                        val device = rec.routedDevice?.type
                        Log.i("Listen", "source=$source rms=${kotlin.math.sqrt(sum / count).toInt()} hz=${meter.hz} device=$device")
                        sum = 0.0
                        count = 0
                    }
                }
            }
            rec.release()
            file.close()
        }
    }

    override fun onStop() {
        super.onStop()
        running = false
        finish()
    }
}
