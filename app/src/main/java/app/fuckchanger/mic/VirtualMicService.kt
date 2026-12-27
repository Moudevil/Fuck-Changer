package app.fuckchanger.mic

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.annotation.Keep
import kotlin.system.exitProcess

/** Shizuku starts this in its own process, as the shell user. */
@Keep
class VirtualMicService(context: Context) : IVirtualMic.Stub() {
    private val injector = MicInjector(ShellContext(context).also { it.installAsApplication() })

    override fun start(params: FloatArray, speakerHz: Float): String? = try {
        injector.start(params, speakerHz)
        null
    } catch (e: Throwable) {
        Log.e("VirtualMic", "start", e)
        e.message ?: e.javaClass.simpleName
    }

    override fun stop() = injector.stop()

    override fun setParams(params: FloatArray) = injector.set(params)

    override fun status() = Bundle().apply {
        putBoolean("running", injector.isRunning)
        putFloat("level", injector.level)
        putString("error", injector.error)
        if (injector.isRunning) {
            val clients = injector.clients()
            putBoolean("micMuted", injector.micMuted())
            putStringArray("names", clients.map { it.name }.toTypedArray())
            putBooleanArray("changed", clients.map { it.changed }.toBooleanArray())
            putBooleanArray("muted", clients.map { it.muted }.toBooleanArray())
        }
    }

    override fun destroy() {
        injector.stop()
        exitProcess(0)
    }
}
