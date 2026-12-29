package rikka.shizuku.server

import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Apps suspended for a limited time on behalf of a client. The server keeps the record, so an app
 * never stays suspended because the client crashed, was removed, or lost its connection.
 *
 * Time is wall-clock, since a lease has to survive a server restart. Setting the clock back only
 * lengthens a lease; [MAX_DURATION_MS] past the time it was taken ends it either way.
 */
class SuspensionLeases(
    private val store: Store,
    private val system: System,
) {
    data class Lease(
        val uid: Int,
        val packageName: String,
        val takenAt: Long,
        val expiresAt: Long,
        val bootId: String?,
    ) {
        val userId get() = uid / PER_USER_RANGE
    }

    interface Store {
        fun load(): List<Lease>

        fun save(leases: List<Lease>)
    }

    interface System {
        fun now(): Long

        fun bootId(): String

        fun setSuspended(
            packageName: String,
            userId: Int,
            suspended: Boolean,
        ): Boolean

        fun isSuspended(
            packageName: String,
            userId: Int,
        ): Boolean

        fun isInstalled(
            packageName: String,
            userId: Int,
        ): Boolean

        fun uidExists(uid: Int): Boolean

        /** Calls [checkNow] after [delayMs]; a later call replaces an earlier one. */
        fun schedule(delayMs: Long)
    }

    private var leases = store.load()

    /** Apps that could not be resumed, and when to try again. */
    private val retryAt = mutableMapOf<Pair<String, Int>, Long>()

    @Synchronized
    fun take(
        uid: Int,
        packageName: String,
        durationMs: Long,
        clearOnBoot: Boolean,
    ): Boolean {
        if (durationMs < 0 || (durationMs == 0L && !clearOnBoot)) return false
        val userId = uid / PER_USER_RANGE
        val held = leases.any { it.packageName == packageName && it.userId == userId }
        // Suspended by the user or another tool: not ours to undo later.
        if (!held && system.isSuspended(packageName, userId)) return false
        val now = system.now()
        val lease =
            Lease(
                uid,
                packageName,
                now,
                if (durationMs == 0L) Long.MAX_VALUE else now + durationMs.coerceAtMost(MAX_DURATION_MS),
                if (clearOnBoot) system.bootId() else null,
            )
        val before = leases
        // Written before suspending: a crash in between leaves a record to clean up, not a stuck app.
        update(leases.filterNot { it.uid == uid && it.packageName == packageName } + lease)
        if (system.setSuspended(packageName, userId, true)) {
            scheduleNext()
            return true
        }
        update(before)
        return false
    }

    /** Ends every lease [uid] holds; returns how many apps can be used again. */
    @Synchronized
    fun releaseAll(uid: Int): Int = release { it.uid == uid }

    /** Someone unsuspended the app outright, so no lease on it means anything any more. */
    @Synchronized
    fun forget(
        packageName: String,
        userId: Int,
    ) {
        if (leases.any { it.packageName == packageName && it.userId == userId }) {
            update(leases.filterNot { it.packageName == packageName && it.userId == userId })
        }
    }

    @Synchronized
    fun heldBy(uid: Int): List<String> = leases.filter { it.uid == uid }.map { it.packageName }

    /** Ends leases that ran out, belong to an earlier boot, or whose holder is gone. */
    @Synchronized
    fun checkNow() {
        val now = system.now()
        val boot = system.bootId()
        retryAt.keys.retainAll { key -> leases.any { key == it.packageName to it.userId } }
        // A clock set back must not stretch the wait.
        retryAt.values.removeAll { now >= it || it > now + RETRY_MS }
        release {
            (it.packageName to it.userId) !in retryAt &&
                (
                    now >= it.expiresAt ||
                        (it.expiresAt != Long.MAX_VALUE && now < it.takenAt - CLOCK_SLACK_MS) ||
                        (it.bootId != null && it.bootId != boot) ||
                        !system.uidExists(it.uid)
                )
        }
        scheduleNext()
    }

    private fun release(which: (Lease) -> Boolean): Int {
        val (ending, staying) = leases.partition(which)
        if (ending.isEmpty()) return 0
        var restored = 0
        val failed = mutableListOf<Lease>()
        for ((key, group) in ending.groupBy { it.packageName to it.userId }) {
            val (pkg, userId) = key
            when {
                staying.any { it.packageName == pkg && it.userId == userId } -> {}
                system.setSuspended(pkg, userId, false) -> restored++
                // Kept to try again later: another app (Digital Wellbeing, an admin) may still hold it.
                system.isInstalled(pkg, userId) -> failed += group.map { it.copy(expiresAt = 0) }.also { retryAt[key] = system.now() + RETRY_MS }
            }
        }
        update(staying + failed)
        return restored
    }

    private fun scheduleNext() {
        val next = leases.minOfOrNull { maxOf(it.expiresAt, retryAt[it.packageName to it.userId] ?: 0) } ?: return
        system.schedule((next - system.now()).coerceIn(MIN_CHECK_MS, MAX_CHECK_MS))
    }

    private fun update(new: List<Lease>) {
        leases = new
        store.save(new)
    }

    class FileStore(
        file: File,
    ) : Store {
        private val file = AtomicFile(file)

        override fun load(): List<Lease> =
            try {
                if (!file.baseFile.exists()) emptyList() else parse(String(file.readFully()))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read suspension leases", e)
                emptyList()
            }

        override fun save(leases: List<Lease>) {
            try {
                val out = file.startWrite()
                try {
                    out.write(format(leases).toByteArray())
                    file.finishWrite(out)
                } catch (e: Exception) {
                    file.failWrite(out)
                    throw e
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save suspension leases", e)
            }
        }
    }

    companion object {
        private const val TAG = "SuspensionLeases"
        private const val PER_USER_RANGE = 100000
        internal const val RETRY_MS = 15 * 60 * 1000L
        private const val CLOCK_SLACK_MS = 60 * 60 * 1000L

        const val MAX_DURATION_MS = 30L * 24 * 60 * 60 * 1000
        private const val MIN_CHECK_MS = 1000L

        // A handler's delay stops counting while the phone sleeps, so never wait long in one go.
        const val MAX_CHECK_MS = 60 * 1000L

        fun parse(json: String): List<Lease> {
            val array = JSONArray(json)
            return (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Lease(
                    o.getInt("uid"),
                    o.getString("pkg"),
                    o.getLong("taken"),
                    o.getLong("expires"),
                    if (o.has("boot")) o.getString("boot") else null,
                )
            }
        }

        fun format(leases: List<Lease>): String =
            JSONArray()
                .apply {
                    leases.forEach { l ->
                        put(
                            JSONObject()
                                .put("uid", l.uid)
                                .put("pkg", l.packageName)
                                .put("taken", l.takenAt)
                                .put("expires", l.expiresAt)
                                .apply { l.bootId?.let { put("boot", it) } },
                        )
                    }
                }.toString()
    }
}
