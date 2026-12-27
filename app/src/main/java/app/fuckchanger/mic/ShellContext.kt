package app.fuckchanger.mic

import android.annotation.SuppressLint
import android.app.Application
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Process

/**
 * Android checks that the calling uid owns the package name it claims. Our code
 * in the Shizuku process runs as the shell user, so it has to say it is
 * `com.android.shell`, not this app.
 */
class ShellContext(base: Context) : ContextWrapper(base) {
    override fun getPackageName() = SHELL
    override fun getOpPackageName() = SHELL
    override fun getApplicationContext(): Context = this
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()

    /** AudioTrack takes its identity from the process-wide application object. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    fun installAsApplication() {
        val app = Application()
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, this)
        val at = Class.forName("android.app.ActivityThread")
        val current = at.getDeclaredMethod("currentActivityThread").invoke(null)
        at.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(current, app)
    }

    companion object {
        const val SHELL = "com.android.shell"
    }
}
