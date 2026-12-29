package rikka.shizuku.server.overlay

import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** One resource an overlay replaces. [value] is what the client sent, see [ResourceOverlayEngine.parseInt]. */
data class OverlayEntry(val resourceName: String, val type: Int, val value: String)

/** A fabricated overlay as the system lists it. */
data class OverlayState(val identifier: String, val enabled: Boolean)

/** The raw overlay service calls, apart from the rules in [ResourceOverlayEngine] so those can be tested. */
interface OverlayBackend {
    fun register(owner: String, name: String, target: String, entries: List<OverlayEntry>)

    fun setEnabled(identifier: String, enabled: Boolean, userId: Int)

    fun unregister(identifier: String)

    fun list(userId: Int): List<OverlayState>
}

/**
 * Fabricated resource overlays (Android 12+) for Plus API clients.
 *
 * Rules, all from testing on One UI 9 / Android 17:
 *  - Android refuses fabricated overlays from a non-root shell, so this needs a server running as
 *    root and says so rather than failing quietly.
 *  - Overlays belong to [OWNER], which is always installed. Unregistering one whose owner isn't
 *    installed can hang the overlay service inside system_server.
 *  - Registering leaves an overlay off; it has to be enabled in a second transaction.
 *  - A hung overlay service can't be cancelled. After one timeout every call fails at once instead
 *    of tying up another binder thread. A restart of the phone, and so of this server, clears it.
 *
 * Clients pick short names. The overlay's real name carries the client's package, so a client can
 * only replace, switch, remove or list its own.
 */
class ResourceOverlayEngine(
    private val backend: OverlayBackend,
    private val isRoot: () -> Boolean,
    private val timeoutMs: Long = 8_000,
) {
    @Volatile
    private var stuck = false

    private val executor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "resource-overlays").apply { isDaemon = true } }
    }

    /** Registers or replaces the caller's overlay [name] and turns it on. */
    fun set(callerPackage: String, name: String, target: String, entries: List<OverlayEntry>, userId: Int) {
        require(entries.isNotEmpty()) { "no resources given" }
        entries.forEach { if (it.type != TYPE_STRING) parseInt(it.value) }
        val fullName = fullName(callerPackage, name)
        val id = "$OWNER:$fullName"
        guarded("set $id") {
            val existed = backend.list(userId).any { it.identifier == id }
            backend.register(OWNER, fullName, target, entries)
            try {
                backend.setEnabled(id, true, userId)
            } catch (e: Exception) {
                // Don't leave behind a new overlay that does nothing.
                if (!existed) runCatching { backend.unregister(id) }
                throw e
            }
        }
    }

    /** False when the caller has no overlay called [name]. */
    fun setEnabled(callerPackage: String, name: String, enabled: Boolean, userId: Int): Boolean =
        onExisting(callerPackage, name, userId) { backend.setEnabled(it, enabled, userId) }

    /** False when the caller has no overlay called [name]. */
    fun remove(callerPackage: String, name: String, userId: Int): Boolean =
        onExisting(callerPackage, name, userId) {
            backend.setEnabled(it, false, userId)
            backend.unregister(it)
        }

    /** The caller's overlays as `name:enabled`. */
    fun list(callerPackage: String, userId: Int): List<String> {
        val prefix = "$OWNER:${prefix(callerPackage)}"
        return guarded("list") { backend.list(userId) }
            .filter { it.identifier.startsWith(prefix) }
            .map { "${it.identifier.removePrefix(prefix)}:${it.enabled}" }
    }

    private fun onExisting(callerPackage: String, name: String, userId: Int, block: (String) -> Unit): Boolean {
        val id = "$OWNER:${fullName(callerPackage, name)}"
        return guarded(id) {
            val exists = backend.list(userId).any { it.identifier == id }
            if (exists) block(id)
            exists
        }
    }

    private fun <T> guarded(what: String, block: () -> T): T {
        if (!isRoot()) throw UnsupportedOperationException("resource overlays need Shizuku+ running as root")
        check(!stuck) { "the system overlay service is not responding; restart the phone" }
        // Whoever claims it first decides: the work runs, or the caller gives up.
        val claimed = java.util.concurrent.atomic.AtomicBoolean()
        val started = java.util.concurrent.CountDownLatch(1)
        val future =
            executor.submit<T> {
                started.countDown()
                check(claimed.compareAndSet(false, true)) { "given up while waiting" }
                block()
            }
        // Waiting in line says nothing about the overlay service, so its time limit starts with the
        // work. A call that gives up in line is taken out, so it can't apply after it was refused.
        if (!started.await(timeoutMs, TimeUnit.MILLISECONDS) && claimed.compareAndSet(false, true)) {
            future.cancel(false)
            throw IllegalStateException("busy with other overlay changes ($what); try again")
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            stuck = true
            throw IllegalStateException("the system overlay service did not answer ($what); restart the phone")
        } catch (e: ExecutionException) {
            // Only a few exception types survive the trip back to the client.
            val cause = e.cause ?: e
            if (cause is SecurityException || cause is IllegalArgumentException || cause is IllegalStateException) throw cause
            throw IllegalStateException("$what: ${cause.message ?: cause.javaClass.simpleName}")
        }
    }

    companion object {
        const val OWNER = "com.android.shell"

        /** TypedValue.TYPE_STRING */
        const val TYPE_STRING = 3

        private val NAME = Regex("[A-Za-z][A-Za-z0-9_]{0,63}")

        // ".." can't occur in a package name or in NAME, so com.app's prefix never matches the
        // overlays of com.app.sub. The overlay service itself only allows letters, digits, _ and '.',
        // with a letter after each dot.
        private fun prefix(callerPackage: String) = "shizukuplus.$callerPackage.."

        internal fun fullName(callerPackage: String, name: String): String {
            require(NAME.matches(name)) { "overlay names are up to 64 letters, digits or underscores, starting with a letter" }
            return prefix(callerPackage) + name
        }

        /** A stable name for the one-resource call, so repeating it replaces instead of piling up. */
        fun nameFor(target: String, resourceName: String): String =
            "inject_" + java.util.UUID.nameUUIDFromBytes("$target/$resourceName".toByteArray()).toString().replace("-", "")

        /** Decimal, `0x…` or `#…`. Anything else is an error: it used to become 0 (transparent black). */
        fun parseInt(value: String): Int {
            val v = value.trim()
            val number =
                when {
                    v.startsWith("0x", ignoreCase = true) -> v.drop(2).toLongOrNull(16)
                    v.startsWith("#") -> {
                        val rgb = v.drop(1).toLongOrNull(16)
                        // #RRGGBB is opaque, as in Color.parseColor.
                        if (v.length == 7 && rgb != null) rgb or 0xFF000000L else rgb.takeIf { v.length == 9 }
                    }
                    else -> v.toLongOrNull()
                }
            require(number != null && number in Int.MIN_VALUE..0xFFFFFFFFL) { "not a resource value: $value" }
            return number.toInt()
        }
    }
}
