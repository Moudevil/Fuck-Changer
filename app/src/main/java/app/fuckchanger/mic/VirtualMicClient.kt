package app.fuckchanger.mic

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import app.fuckchanger.BuildConfig
import rikka.shizuku.Shizuku

/** App-side connection to [VirtualMicService] through Shizuku. */
class VirtualMicClient(context: Context, private val onChange: () -> Unit) {
    enum class Access { NOT_RUNNING, NO_PERMISSION, READY }

    var remote: IVirtualMic? = null
        private set

    // daemon: the voice must survive Android killing this app while you are in
    // a game. It keeps running until it is stopped here or Shizuku stops.
    private val args = Shizuku.UserServiceArgs(ComponentName(context, VirtualMicService::class.java))
        .processNameSuffix("mic")
        .daemon(true)
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            remote = IVirtualMic.Stub.asInterface(binder).takeIf { binder.pingBinder() }
            onChange()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            remote = null
            onChange()
        }
    }

    private val onAlive = Shizuku.OnBinderReceivedListener { onChange() }
    private val onDead = Shizuku.OnBinderDeadListener {
        remote = null
        onChange()
    }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> onChange() }

    init {
        Shizuku.addBinderReceivedListenerSticky(onAlive)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    val access: Access
        get() = when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> Access.NOT_RUNNING
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Access.NO_PERMISSION
            else -> Access.READY
        }

    fun requestPermission() = Shizuku.requestPermission(1)

    fun connect() {
        if (access == Access.READY && remote == null) Shizuku.bindUserService(args, connection)
    }

    /** Lets go of the service without ending it. */
    fun close() {
        Shizuku.removeBinderReceivedListener(onAlive)
        Shizuku.removeBinderDeadListener(onDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
        if (remote != null && Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, false)
        remote = null
    }
}
