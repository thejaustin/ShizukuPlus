package af.shizuku.manager.scripting

import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.database.ShizukuProcessUtils
import af.shizuku.manager.plugin.AddOnPackage
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An installed script module. */
class ScriptModule(
    val info: ScriptModuleInfo,
    val dir: File,
    val digest: String,
    val enabled: Boolean,
)

/** A module that was picked and checked but not installed: the user still has to say yes. */
class PendingModule(
    val info: ScriptModuleInfo,
    val dir: File,
    val digest: String,
    val replaces: ScriptModule?,
) {
    enum class Change { SAME, NEW, CHANGED, REMOVED }

    val changes: Map<String, Change> by lazy {
        val new = ScriptModulePackage.files(dir)
        val old = replaces?.let { ScriptModulePackage.files(it.dir) }.orEmpty()
        (new.keys + old.keys).sorted().associateWith { path ->
            val before = old[path]
            val after = new[path]
            when {
                after == null -> Change.REMOVED
                before == null -> Change.NEW
                before.length() == after.length() && before.readBytes().contentEquals(after.readBytes()) -> Change.SAME
                else -> Change.CHANGED
            }
        }
    }
}

/**
 * Installed script modules and running their action.
 *
 * A module is plain shell: nothing here limits what its scripts can do, so installing needs a review and
 * nothing runs without a tap. Files live in no-backup storage, so restoring a backup can't bring scripts in.
 */
object ScriptModules {
    const val TIMEOUT_SECONDS = 120L
    const val EXIT_TIMED_OUT = 124
    private const val OUTPUT_KEPT = 64 * 1024
    private const val SHELL_BASE = "/data/local/tmp/shizukuplus-modules"
    private const val COPY_MARK = ".shizukuplus-copy"

    private fun root(ctx: Context) = File(ctx.noBackupFilesDir, "script_modules")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("script_modules", Context.MODE_PRIVATE)

    suspend fun list(ctx: Context): List<ScriptModule> =
        withContext(Dispatchers.IO) {
            root(ctx)
                .listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
                .orEmpty()
                .mapNotNull { load(ctx, it.name) }
                .sortedBy { it.info.name.lowercase() }
        }

    suspend fun find(
        ctx: Context,
        id: String,
    ): ScriptModule? = withContext(Dispatchers.IO) { load(ctx, id) }

    private fun load(
        ctx: Context,
        id: String,
    ): ScriptModule? {
        val dir = File(root(ctx), id)
        val digest = prefs(ctx).getString("digest_$id", null) ?: return null
        return try {
            ScriptModule(ScriptModulePackage.readInfo(dir), dir, digest, prefs(ctx).getBoolean("enabled_$id", true))
        } catch (e: IOException) {
            Timber.w(e, "Script module can't be read")
            null
        }
    }

    /** Unpacks and checks the picked file. Throws [ModuleRefusedException] or [IOException]. */
    suspend fun prepare(
        ctx: Context,
        uri: Uri,
    ): PendingModule =
        withContext(Dispatchers.IO) {
            val staging = File(root(ctx), ".staging")
            staging.deleteRecursively()
            staging.mkdirs()
            val picked = File.createTempFile("module", ".zip", ctx.cacheDir)
            try {
                val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("The file can't be opened")
                input.use { from -> picked.outputStream().use { AddOnPackage.copyCapped(from, it, ScriptModulePackage.MAX_BYTES) } }
                val info = ScriptModulePackage.unpack(picked, staging)
                PendingModule(info, staging, ScriptModulePackage.digest(staging), load(ctx, info.id))
            } catch (e: Exception) {
                staging.deleteRecursively()
                throw e
            } finally {
                picked.delete()
            }
        }

    /** Installs what the user just reviewed; an update replaces every file. */
    suspend fun install(
        ctx: Context,
        pending: PendingModule,
    ) = withContext(Dispatchers.IO) {
        val id = pending.info.id
        val dir = File(root(ctx), id)
        val old = File(root(ctx), ".old")
        delete(old)
        if (dir.exists() && !dir.renameTo(old)) throw IOException("The old version can't be replaced")
        if (!pending.dir.renameTo(dir)) {
            old.renameTo(dir)
            throw IOException("The module can't be saved")
        }
        prefs(ctx).edit(commit = true) { putString("digest_$id", pending.digest) }
        delete(old)
        log("Module: installed '${pending.info.name}' ${pending.info.version}")
    }

    fun setEnabled(
        ctx: Context,
        id: String,
        enabled: Boolean,
    ) = prefs(ctx).edit { putBoolean("enabled_$id", enabled) }

    suspend fun remove(
        ctx: Context,
        module: ScriptModule,
    ) = withContext(Dispatchers.IO) {
        val id = module.info.id
        delete(module.dir)
        prefs(ctx).edit(commit = true) {
            remove("digest_$id")
            remove("enabled_$id")
        }
        ShizukuProcessUtils.runPrivilegedCapture(arrayOf("sh", "-c", "rm -rf \"$1\" \"$1.pid\"", "sh", "$SHELL_BASE/$id"))
        log("Module: removed '${module.info.name}'")
    }

    /** A script that ran as root may have left files only root can delete. */
    private fun delete(dir: File) {
        if (dir.exists() && !dir.deleteRecursively()) {
            ShizukuProcessUtils.runPrivilegedCapture(arrayOf("rm", "-rf", dir.path))
        }
    }

    /**
     * Runs the module's action and returns its exit code. [onOutput] gets the newest output (up to 64 KB)
     * as it arrives, on a background thread.
     */
    suspend fun runAction(
        module: ScriptModule,
        onOutput: (String) -> Unit,
    ): Int =
        withContext(Dispatchers.IO) {
            val action = module.info.action ?: throw IOException("This module has no action")
            if (!Shizuku.pingBinder()) throw IOException("Shizuku+ isn't running")
            val dir = runtimeDir(module)
            val process =
                Shizuku.newProcess(
                    arrayOf("sh", "-c", RUN, "sh", dir, module.info.id, action, pidFile(module), "$TIMEOUT_SECONDS"),
                    null,
                    null,
                )
            val started = System.nanoTime()
            runCatching { process.outputStream.close() }
            val kept = StringBuffer()
            val reader =
                Thread {
                    try {
                        process.inputStream.reader().use { input ->
                            val buf = CharArray(4096)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                kept.append(buf, 0, n)
                                if (kept.length > OUTPUT_KEPT) kept.delete(0, kept.length - OUTPUT_KEPT)
                                onOutput(kept.toString())
                            }
                        }
                    } catch (e: IOException) {
                        Timber.v(e, "Module output ended")
                    }
                }
            reader.isDaemon = true
            reader.start()
            // The shell ends the script at the limit; the extra time is for a shell that is stuck itself.
            val finished = process.waitForTimeout(TIMEOUT_SECONDS + 10, TimeUnit.SECONDS)
            val seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started)
            val exit = if (!finished || seconds >= TIMEOUT_SECONDS) EXIT_TIMED_OUT else process.exitValue()
            // Something the script left running can hold the output open, so don't wait for its end.
            reader.join(1500)
            process.destroy()
            log("Module: ran '${module.info.name}' (exit $exit)")
            exit
        }

    /** Ends a running action and everything it started in its group. */
    suspend fun stopAction(module: ScriptModule) =
        withContext(Dispatchers.IO) {
            ShizukuProcessUtils.runPrivilegedCapture(
                arrayOf("sh", "-c", "p=$(cat \"$1\") && [ \"\$p\" -gt 1 ] && kill -TERM -\"\$p\"", "sh", pidFile(module)),
            )
            Unit
        }

    // A root script must never run from a folder the shell user can write to, so root uses the app's own copy.
    private val isRoot get() = Shizuku.getUid() == 0

    private fun pidFile(module: ScriptModule) = if (isRoot) "${module.dir.path}.pid" else "$SHELL_BASE/${module.info.id}.pid"

    /**
     * The folder scripts run from. The shell can't read app storage, so it gets a copy. The copy stays until the
     * module changes: scripts keep settings, logs and PIDs next to themselves.
     */
    private fun runtimeDir(module: ScriptModule): String {
        if (isRoot) return module.dir.path
        val dir = "$SHELL_BASE/${module.info.id}"
        val current = ShizukuProcessUtils.runPrivilegedCapture(arrayOf("cat", "$dir/$COPY_MARK"))
        if (current.stdout.trim() == module.digest) return dir
        val copied =
            ShizukuProcessUtils.runPrivilegedCapture(arrayOf("sh", "-c", COPY, "sh", SHELL_BASE, dir, "$dir/$COPY_MARK", module.digest)) { out ->
                out.use { ScriptModulePackage.writeTar(module.dir, it) }
            }
        if (copied.exitCode != 0) throw IOException(copied.stderr.trim().ifEmpty { "The module can't be copied" })
        return dir
    }

    private fun log(text: String) = ActivityLogManager.log("Shizuku", "af.shizuku.plus.api", text)

    private const val COPY =
        "mkdir -p \"$1\" && chmod 700 \"$1\" && rm -rf \"$2\" && mkdir \"$2\" && tar -x -C \"$2\" && echo \"$4\" > \"$3\""

    // setsid gives the script its own group, so a timeout or Stop also ends what it started. The timer has one
    // too: a plain kill would leave its sleep running, and a late timer could hit a reused ID.
    private const val RUN = """
exec 2>&1
cd "$1" || exit 125
export MODDIR="$1" MODPATH="$1" ASH_STANDALONE=1 SHIZUKU_MODULE_ID="$2"
export SHIZUKU_MODULE_MODE=full SHIZUKU_MODULE_TRUSTED=0 SHIZUKU_MODULE_BACKGROUND=0
setsid sh "$1/$3" </dev/null & p=${'$'}!
echo ${'$'}p > "$4"
setsid sh -c 'sleep "$2"; kill -TERM -$1; sleep 3; kill -KILL -$1' sh ${'$'}p "$5" </dev/null >/dev/null 2>&1 & k=${'$'}!
wait ${'$'}p; r=${'$'}?
kill -KILL -${'$'}k 2>/dev/null
rm -f "$4"
exit ${'$'}r
"""
}
