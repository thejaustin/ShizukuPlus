package af.shizuku.manager.utils

import af.shizuku.common.util.UserHandleCompat
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import timber.log.Timber

/**
 * Installs an APK bundled in assets through the Shizuku+ server, the way the Compat Hub card does:
 * the bytes are piped to pm's stdin, because the shell user can't read this app's own storage
 * (#446). Nothing is staged in /data/local/tmp: every app running as shell can write there, so a
 * file could be swapped before pm read it.
 */
object BundledApkInstaller {
    /** The shell command that installs an APK of [size] bytes read from its stdin. */
    internal fun installCommand(
        size: Long,
        userId: Int = UserHandleCompat.myUserId(),
    ): String = "pm install --user $userId -r -S $size 2>&1; echo EXIT:\$?"

    /** Returns null on success, or what went wrong (pm's own message when it refuses). */
    @Suppress("DEPRECATION")
    suspend fun install(
        context: Context,
        asset: String,
    ): String? =
        withContext(Dispatchers.IO) {
            val bytes =
                try {
                    context.assets.open(asset).use { it.readBytes() }
                } catch (e: Exception) {
                    Timber.w(e, "%s isn't bundled", asset)
                    return@withContext e.message ?: "missing $asset"
                }
            if (!Shizuku.pingBinder()) return@withContext "Shizuku+ isn't running"
            val script = installCommand(bytes.size.toLong())
            val process =
                try {
                    Shizuku.newProcess(arrayOf("sh", "-c", script), null, null)
                } catch (e: Exception) {
                    return@withContext e.message ?: e.javaClass.simpleName
                }
            try {
                process.outputStream.use { it.write(bytes) }
                val output = process.inputStream.bufferedReader().readText()
                process.waitFor()
                if (output.contains("EXIT:0")) {
                    null
                } else {
                    output
                        .lineSequence()
                        .firstOrNull { it.startsWith("Failure") || it.contains("INSTALL_FAILED") }
                        ?: output.substringBefore("EXIT:").trim().ifBlank { "install failed" }
                }
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { process.destroy() }
            }
        }

    fun isInstalled(
        context: Context,
        packageName: String,
    ): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)

    fun isBundled(
        context: Context,
        asset: String,
    ): Boolean = runCatching { context.assets.open(asset).close() }.isSuccess
}
