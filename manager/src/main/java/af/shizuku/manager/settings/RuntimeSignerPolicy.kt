package af.shizuku.manager.settings

import af.shizuku.common.util.TrustedSigners
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * The serving manager's private, per-profile policy survives restarts but is never backed up.
 * Serialize file changes and Binder calls so a slow reconnect cannot undo a more recent removal.
 */
internal object RuntimeSignerPolicy {
    private val digest = Regex("[0-9a-f]{64}")
    private const val MAX_CERTIFICATES = 256

    data class State(
        val desired: Set<String>,
        val confirmed: Boolean,
    )

    private fun file(context: Context): AtomicFile =
        AtomicFile(File(context.createDeviceProtectedStorageContext().noBackupFilesDir, "trusted-signing-certificates"))

    private fun decode(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        require(text.length <= MAX_CERTIFICATES * 65)
        val entries = text.split(',')
        require(entries.size <= MAX_CERTIFICATES && entries.all(digest::matches))
        return entries.toSortedSet()
    }

    /** A missing policy is empty. A damaged or unreadable store must never be replaced with server data. */
    private fun read(file: AtomicFile): Set<String> =
        try {
            decode(file.openRead().bufferedReader(Charsets.US_ASCII).use { it.readText() })
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists()) throw e
            emptySet()
        }

    private fun write(
        file: AtomicFile,
        values: Set<String>,
    ) {
        val out = file.startWrite()
        try {
            out.write(values.joinToString(",").toByteArray(Charsets.US_ASCII))
            out.fd.sync()
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
        if (read(file) != values) throw IOException("Signing certificate policy could not be saved")
    }

    private fun send(values: Set<String>): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            val server = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return false
            applySnapshot(server, values)
        } catch (_: Exception) {
            false
        }
    }

    internal fun applySnapshot(
        server: IShizukuService,
        values: Set<String>,
    ): Boolean {
        // An older server treats unknown setting names as ordinary values. Check capability
        // first, then send the complete desired list even when it is empty.
        if (server.getPlusSetting(TrustedSigners.POLICY_LIST) == null) return false
        server.setPlusSetting(TrustedSigners.POLICY_REPLACE, values.joinToString(","))
        val actual = server.getPlusSetting(TrustedSigners.POLICY_LIST) ?: return false
        return decode(actual) == values
    }

    private fun loadOrClear(file: AtomicFile): Set<String> =
        try {
            read(file)
        } catch (e: Exception) {
            send(emptySet())
            throw e
        }

    @Synchronized
    fun reconcile(context: Context): State {
        val desired = loadOrClear(file(context))
        return State(desired, send(desired))
    }

    @Synchronized
    fun change(
        context: Context,
        certificate: String,
        enroll: Boolean,
    ): State {
        require(digest.matches(certificate))
        val policyFile = file(context)
        val existing = loadOrClear(policyFile)
        val desired = existing.toSortedSet()
        if (enroll) desired.add(certificate) else desired.remove(certificate)
        require(desired.size <= MAX_CERTIFICATES)
        if (desired != existing) write(policyFile, desired)
        return State(desired, send(desired))
    }
}
