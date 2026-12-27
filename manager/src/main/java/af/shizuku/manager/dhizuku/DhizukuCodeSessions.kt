package af.shizuku.manager.dhizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import com.rosan.dhizuku.aidl.IDhizukuRemoteProcess
import com.rosan.dhizuku.aidl.IDhizukuUserServiceConnection
import timber.log.Timber
import kotlin.concurrent.thread

/**
 * The code Dhizuku clients have running through us: user services, each in a process of its own,
 * and remote processes. Lives in the app's main process. Who may get here is decided by the
 * provider; this only keeps track, and stops everything of an app that loses access.
 */
object DhizukuCodeSessions {
    private const val TAG = "DhizukuCode"

    // Dhizuku-API's DhizukuUserServiceError.START_FAILED.
    private const val START_FAILED = 2
    private const val PARAM_COMPONENT = "component"

    private data class Key(
        val uid: Int,
        val component: ComponentName,
    )

    private class Client(
        val pid: Int,
        val connection: IDhizukuUserServiceConnection,
        val death: IBinder.DeathRecipient,
    )

    private class Session(
        val key: Key,
        val slot: Class<out DhizukuUserServiceHost>,
        val context: Context,
    ) : ServiceConnection {
        val clients = LinkedHashMap<IBinder, Client>()
        var binding = false
        var host: IBinder? = null
        var service: IBinder? = null

        override fun onServiceConnected(
            name: ComponentName,
            binder: IBinder,
        ) = hostConnected(this, binder)

        override fun onServiceDisconnected(name: ComponentName) = sessionDied(this)

        override fun onBindingDied(name: ComponentName) = sessionDied(this)
    }

    private val sessions = HashMap<Key, Session>()

    // Taken from the head and returned to the tail, so a process that is still exiting is the
    // last to be reused.
    private val freeSlots =
        ArrayDeque<Class<out DhizukuUserServiceHost>>(
            listOf(
                DhizukuUserServiceHost.Slot0::class.java,
                DhizukuUserServiceHost.Slot1::class.java,
                DhizukuUserServiceHost.Slot2::class.java,
                DhizukuUserServiceHost.Slot3::class.java,
            ),
        )

    private val processes = HashMap<DhizukuRemoteProcess, Context>()

    /** The hosts exit when this dies with the main process, so nothing outlives our records. */
    private val ownerToken by lazy { Binder() }

    @Synchronized
    fun bind(
        context: Context,
        uid: Int,
        pid: Int,
        component: ComponentName,
        connection: IDhizukuUserServiceConnection,
    ) {
        val key = Key(uid, component)
        val session =
            sessions[key] ?: run {
                val slot =
                    checkNotNull(freeSlots.removeFirstOrNull()) {
                        "Too many Dhizuku user services are running"
                    }
                Session(key, slot, context.applicationContext).also { sessions[key] = it }
            }
        val id = connection.asBinder()
        if (id !in session.clients) {
            val death = IBinder.DeathRecipient { removeClient(session, id) }
            try {
                id.linkToDeath(death, 0)
            } catch (e: android.os.RemoteException) {
                // The client is already gone.
                if (session.clients.isEmpty()) end(session)
                return
            }
            session.clients[id] = Client(pid, connection, death)
        }
        val running = session.service
        if (running != null) {
            notifyConnected(connection, component, running)
        } else if (!session.binding) {
            session.binding = true
            val bound =
                runCatching {
                    session.context.bindService(Intent(session.context, session.slot), session, Context.BIND_AUTO_CREATE)
                }.getOrElse {
                    Timber.tag(TAG).w(it, "bindService failed")
                    false
                }
            if (!bound) fail(session)
        }
        updateKeepAlive(session.context)
    }

    /** Drops every connection one client process has to [component]. */
    @Synchronized
    fun unbind(
        uid: Int,
        pid: Int,
        component: ComponentName,
    ) {
        val session = sessions[Key(uid, component)] ?: return
        session.clients
            .filterValues { it.pid == pid }
            .keys
            .toList()
            .forEach { removeClient(session, it) }
    }

    @Synchronized
    fun unbind(
        uid: Int,
        component: ComponentName,
        connection: IDhizukuUserServiceConnection,
    ) {
        val session = sessions[Key(uid, component)] ?: return
        removeClient(session, connection.asBinder())
    }

    /** [clientBinder], when we have it, ends the process with the app that started it. */
    fun startProcess(
        context: Context,
        uid: Int,
        clientBinder: IBinder?,
        command: Array<String>,
        environment: Map<String, String>,
        directory: String?,
    ): IDhizukuRemoteProcess {
        val builder = ProcessBuilder(*command)
        builder.environment().putAll(environment)
        if (directory != null) builder.directory(java.io.File(directory))
        val app = context.applicationContext
        val remote = DhizukuRemoteProcess(builder.start(), uid)
        synchronized(this) {
            processes[remote] = app
            updateKeepAlive(app)
        }
        val death = IBinder.DeathRecipient { remote.kill() }
        val linked = clientBinder != null && runCatching { clientBinder.linkToDeath(death, 0) }.isSuccess
        thread(name = "DhizukuProcessWait", isDaemon = true) {
            runCatching { remote.waitForExit() }
            if (linked) runCatching { clientBinder?.unlinkToDeath(death, 0) }
            synchronized(this) {
                processes.remove(remote)
                updateKeepAlive(app)
            }
        }
        return remote
    }

    @Synchronized
    fun stopUid(uid: Int) = stop { it == uid }

    @JvmStatic
    @Synchronized
    fun stopAll() = stop { true }

    private fun stop(matches: (Int) -> Boolean) {
        sessions.values.filter { matches(it.key.uid) }.forEach(::end)
        processes.keys.filter { matches(it.ownerUid) }.forEach { it.kill() }
    }

    @Synchronized
    private fun removeClient(
        session: Session,
        id: IBinder,
    ) {
        val client = session.clients.remove(id) ?: return
        runCatching { id.unlinkToDeath(client.death, 0) }
        if (session.clients.isEmpty()) end(session)
    }

    private fun hostConnected(
        session: Session,
        host: IBinder,
    ) {
        synchronized(this) {
            if (sessions[session.key] !== session || session.host != null) return
            session.host = host
        }
        // Off the main thread: it runs the client's constructor in the other process.
        thread(name = "DhizukuUserServiceStart") {
            val service =
                runCatching { DhizukuUserServiceHost.start(host, ownerToken, session.key.component, session.key.uid) }
                    .onFailure { Timber.tag(TAG).w(it, "Could not start %s", session.key.component) }
                    .getOrNull()
            synchronized(this) {
                if (sessions[session.key] !== session) {
                    DhizukuUserServiceHost.quit(host)
                } else if (service == null) {
                    fail(session)
                } else {
                    session.service = service
                    session.clients.values.forEach { notifyConnected(it.connection, session.key.component, service) }
                }
            }
        }
    }

    // Clients link to the service binder's death themselves.
    @Synchronized
    private fun sessionDied(session: Session) {
        if (sessions[session.key] === session) end(session)
    }

    private fun fail(session: Session) {
        session.clients.values.forEach {
            runCatching { it.connection.failed(componentBundle(session.key.component), START_FAILED) }
        }
        end(session)
    }

    private fun end(session: Session) {
        if (sessions[session.key] !== session) return
        sessions.remove(session.key)
        session.clients.forEach { (id, client) -> runCatching { id.unlinkToDeath(client.death, 0) } }
        session.clients.clear()
        runCatching { session.context.unbindService(session) }
        session.host?.let { DhizukuUserServiceHost.quit(it) }
        freeSlots.addLast(session.slot)
        updateKeepAlive(session.context)
    }

    private fun notifyConnected(
        connection: IDhizukuUserServiceConnection,
        component: ComponentName,
        service: IBinder,
    ) {
        runCatching { connection.connected(componentBundle(component), service) }
    }

    private fun componentBundle(component: ComponentName) = Bundle().apply { putParcelable(PARAM_COMPONENT, component) }

    private fun updateKeepAlive(context: Context) {
        DhizukuCodeKeepAlive.set(context, sessions.isNotEmpty() || processes.isNotEmpty())
    }
}
