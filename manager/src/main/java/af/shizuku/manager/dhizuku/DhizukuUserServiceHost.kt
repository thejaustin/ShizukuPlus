package af.shizuku.manager.dhizuku

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import timber.log.Timber
import java.io.File
import kotlin.system.exitProcess

/**
 * Loads one Dhizuku client's user service into a process of its own (see the manifest). The
 * process has this app's uid, which is what gives the service device owner rights, and also
 * everything else this app can do; only apps the user allowed to run code get here.
 *
 * The separate process keeps a crashing client out of the main process. It is not a security
 * boundary.
 */
abstract class DhizukuUserServiceHost : Service() {
    class Slot0 : DhizukuUserServiceHost()

    class Slot1 : DhizukuUserServiceHost()

    class Slot2 : DhizukuUserServiceHost()

    class Slot3 : DhizukuUserServiceHost()

    private var userService: IBinder? = null
    private var loaded: ComponentName? = null

    private val binder =
        object : Binder() {
            // Lets the provider's relay recognise this as ours and refuse it: a relayed call has
            // our uid, so it would pass the check below without the user's permission to run code.
            override fun getInterfaceDescriptor(): String = DESCRIPTOR

            override fun onTransact(
                code: Int,
                data: Parcel,
                reply: Parcel?,
                flags: Int,
            ): Boolean {
                if (code != TRANSACTION_START && code != TRANSACTION_QUIT) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(DESCRIPTOR)
                if (Binder.getCallingUid() != Process.myUid()) return false
                if (code == TRANSACTION_QUIT) quitProcess()
                try {
                    val owner = data.readStrongBinder()
                    owner.linkToDeath({ quitProcess() }, 0)
                    val component = ComponentName(data.readString()!!, data.readString()!!)
                    val service = load(component, data.readInt())
                    reply?.writeNoException()
                    reply?.writeStrongBinder(service)
                } catch (e: Throwable) {
                    Timber.e(e, "Dhizuku user service did not start")
                    reply?.writeException(IllegalStateException(e.toString()))
                }
                return true
            }
        }

    override fun onBind(intent: Intent?): IBinder = binder

    @Synchronized
    private fun load(
        component: ComponentName,
        clientUid: Int,
    ): IBinder {
        if (!DhizukuCodeRules.isOwnPackage(component.packageName, packageManager.getPackagesForUid(clientUid))) {
            throw SecurityException("${component.packageName} does not belong to uid $clientUid")
        }
        userService?.let {
            check(loaded == component) { "Process already in use" }
            return it
        }
        val client = createPackageContext(component.packageName, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
        val type = client.classLoader.loadClass(component.className)
        // Dhizuku's contract: a (Context) constructor if there is one, else the empty one, and
        // the context is the server's.
        val withContext = runCatching { type.getConstructor(Context::class.java) }.getOrNull()
        val instance = if (withContext != null) withContext.newInstance(applicationContext) else type.getConstructor().newInstance()
        val service = instance as IBinder
        notifyService(service, USER_SERVICE_CREATE)
        loaded = component
        userService = service
        return service
    }

    private fun quitProcess(): Nothing {
        userService?.let { runCatching { notifyService(it, USER_SERVICE_DESTROY) } }
        exitProcess(0)
    }

    // Transaction codes 1 and 2 of a Dhizuku user service are its create and destroy calls.
    private fun notifyService(
        service: IBinder,
        code: Int,
    ) {
        val descriptor = service.interfaceDescriptor ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            service.transact(IBinder.FIRST_CALL_TRANSACTION + code, data, reply, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    companion object {
        private const val DESCRIPTOR = "af.shizuku.manager.dhizuku.IUserServiceHost"
        private const val TRANSACTION_START = IBinder.FIRST_CALL_TRANSACTION
        private const val TRANSACTION_QUIT = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val USER_SERVICE_CREATE = 1
        private const val USER_SERVICE_DESTROY = 2
        private const val PROCESS_MARKER = ":dhizuku_user"

        /** Whether this process is one of the hosts, which must skip the app's start-up work. */
        @JvmStatic
        fun isHostProcess(): Boolean =
            runCatching { File("/proc/self/cmdline").readText().substringBefore('\u0000') }
                .getOrDefault("")
                .contains(PROCESS_MARKER)

        internal fun start(
            host: IBinder,
            owner: IBinder,
            component: ComponentName,
            clientUid: Int,
        ): IBinder? {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR)
                data.writeStrongBinder(owner)
                data.writeString(component.packageName)
                data.writeString(component.className)
                data.writeInt(clientUid)
                host.transact(TRANSACTION_START, data, reply, 0)
                reply.readException()
                reply.readStrongBinder()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        internal fun quit(host: IBinder) {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR)
                runCatching { host.transact(TRANSACTION_QUIT, data, null, IBinder.FLAG_ONEWAY) }
            } finally {
                data.recycle()
            }
        }
    }
}
