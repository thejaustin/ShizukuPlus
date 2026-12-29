package rikka.shizuku.server

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteCallbackList
import android.util.Log
import af.shizuku.common.util.UserHandleCompat
import af.shizuku.server.ITaskStackCallback

/**
 * Passes the system's task events on to clients. Listens to the system only while someone is
 * registered. The listener interfaces gain methods with every Android version, so instead of
 * implementing one, a plain Binder reads the few transactions needed, found by name.
 *
 * @param allowed whether a client (uid, pid) may still use the task manager.
 */
@SuppressLint("PrivateApi")
internal class TaskEvents(
    private val activityTaskManager: () -> Any?,
    private val allowed: (Int, Int) -> Boolean,
) {
    private data class Client(
        val uid: Int,
        val pid: Int,
    )

    private val clients =
        object : RemoteCallbackList<ITaskStackCallback>() {
            override fun onCallbackDied(
                callback: ITaskStackCallback?,
                cookie: Any?,
            ) = stopIfUnused()
        }
    private var stopListening: (() -> Unit)? = null

    val supported: Boolean by lazy { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && listenerCodes(STACK_LISTENER).isNotEmpty() }

    @Synchronized
    fun register(callback: ITaskStackCallback): Boolean {
        if (!supported) return false
        clients.unregister(callback)
        if (!clients.register(callback, Client(Binder.getCallingUid(), Binder.getCallingPid()))) return false
        if (stopListening != null) return true
        stopListening = listen()
        if (stopListening == null) {
            clients.unregister(callback)
            return false
        }
        return true
    }

    @Synchronized
    fun unregister(callback: ITaskStackCallback): Boolean = clients.unregister(callback).also { stopIfUnused() }

    @Synchronized
    private fun stopIfUnused() {
        if (clients.registeredCallbackCount > 0) return
        stopListening?.let { stop -> runCatching(stop).onFailure { Log.w(TAG, "Couldn't stop listening", it) } }
        stopListening = null
    }

    private fun listen(): (() -> Unit)? {
        val identity = Binder.clearCallingIdentity()
        return try {
            val atm = activityTaskManager() ?: return null
            val stopStack = attach(atm, STACK_LISTENER, "registerTaskStackListener", "unregisterTaskStackListener")
            // Android 17 moved screenshot events to their own service; optional everywhere.
            val stopSnapshots =
                runCatching {
                    atm.javaClass.methods
                        .firstOrNull { it.name == "getTaskSnapshotManager" && it.parameterCount == 0 }
                        ?.invoke(atm)
                        ?.let { attach(it, SNAPSHOT_LISTENER, "registerTaskSnapshotListener", "unregisterTaskSnapshotListener") }
                }.getOrNull()
            val stop: () -> Unit = {
                stopSnapshots?.let { runCatching(it) }
                stopStack()
            }
            stop
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't listen for task changes", e)
            null
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun attach(
        service: Any,
        listenerName: String,
        register: String,
        unregister: String,
    ): () -> Unit {
        val listenerClass = Class.forName(listenerName)
        val binder = Listener(listenerName, listenerCodes(listenerName))
        val listener = Class.forName("$listenerName\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        service.javaClass.getMethod(register, listenerClass).invoke(service, listener)
        // The lambda also keeps the binder reachable while the system holds only a proxy to it.
        return { service.javaClass.getMethod(unregister, listenerClass).invoke(service, binder.let { listener }) }
    }

    private inner class Listener(
        private val descriptor: String,
        private val names: Map<Int, String>,
    ) : Binder() {
        override fun onTransact(
            code: Int,
            data: Parcel,
            reply: Parcel?,
            flags: Int,
        ): Boolean {
            if (code !in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            try {
                when (names[code]) {
                    "onTaskStackChanged" -> send(null) { it.onTaskStackChanged() }
                    "onTaskRemoved" -> {
                        data.enforceInterface(descriptor)
                        val id = data.readInt()
                        send(null) { it.onTaskRemoved(id) }
                    }
                    "onTaskSnapshotChanged" -> {
                        data.enforceInterface(descriptor)
                        val id = data.readInt()
                        send(null) { it.onTaskSnapshotChanged(id) }
                    }
                    "onTaskMovedToFront" -> {
                        data.enforceInterface(descriptor)
                        if (data.readInt() != 0) {
                            val task = ActivityManager.RunningTaskInfo.CREATOR.createFromParcel(data)
                            val userId = runCatching { task.javaClass.getField("userId").getInt(task) }.getOrNull()
                            send(userId) { it.onTaskMovedToFront(task.taskId) }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read ${names[code]}", e)
            }
            return true
        }
    }

    /** [userId] limits the event to that user's clients; null when the event says nothing about whose task it is. */
    private fun send(
        userId: Int?,
        event: (ITaskStackCallback) -> Unit,
    ) = synchronized(clients) {
        val n = clients.beginBroadcast()
        try {
            for (i in 0 until n) {
                val client = clients.getBroadcastCookie(i) as Client
                if (userId != null && UserHandleCompat.getUserId(client.uid) != userId) continue
                // Access taken back after registering counts at once.
                if (!allowed(client.uid, client.pid)) continue
                runCatching { event(clients.getBroadcastItem(i)) }
            }
        } finally {
            clients.finishBroadcast()
        }
    }

    companion object {
        private const val TAG = "TaskEvents"
        private const val STACK_LISTENER = "android.app.ITaskStackListener"
        private const val SNAPSHOT_LISTENER = "android.window.ITaskSnapshotListener"
        private val WANTED = listOf("onTaskStackChanged", "onTaskRemoved", "onTaskMovedToFront", "onTaskSnapshotChanged")

        private fun listenerCodes(listener: String): Map<Int, String> =
            runCatching {
                val stub = Class.forName("$listener\$Stub")
                WANTED
                    .mapNotNull { name ->
                        runCatching { stub.getDeclaredField("TRANSACTION_$name").apply { isAccessible = true }.getInt(null) to name }.getOrNull()
                    }.toMap()
            }.getOrDefault(emptyMap())
    }
}
