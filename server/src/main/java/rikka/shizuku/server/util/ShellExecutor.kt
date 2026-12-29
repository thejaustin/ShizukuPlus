package rikka.shizuku.server.util

import android.util.Log
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs a command for a binder call. Both outputs are always read, since a command that fills an
 * unread pipe never ends, and one that hangs is stopped instead of holding the binder thread.
 */
object ShellExecutor {
    private const val TAG = "ShellExecutor"
    const val TIMEOUT_MS = 60_000L

    /** Installing an app, or copying and deleting whole folders of game data. */
    const val HEAVY_TIMEOUT_MS = 15 * 60_000L

    private class Result(
        val code: Int,
        val out: String,
    )

    fun exec(vararg args: String): String = run(args, keepOutput = true)?.out.orEmpty()

    /** For the few commands that really take minutes, such as a backup. */
    fun execLong(
        timeoutMs: Long,
        vararg args: String,
    ): String = run(args, keepOutput = true, timeoutMs = timeoutMs)?.out.orEmpty()

    fun execBool(vararg args: String): Boolean = run(args, keepOutput = false)?.code == 0

    fun execCode(vararg args: String): Int = run(args, keepOutput = false)?.code ?: -1

    /** [execCode] for work that depends on file size, where stopping halfway leaves partial files. */
    fun execHeavy(vararg args: String): Int = run(args, keepOutput = false, timeoutMs = HEAVY_TIMEOUT_MS)?.code ?: -1

    /**
     * For commands such as Android's `svc`, which print their help and still exit with 0 when they
     * don't know what was asked. True when it exited with 0 and printed no help.
     */
    fun execKnown(vararg args: String): Boolean = run(args, keepOutput = true)?.let { it.code == 0 && !looksLikeHelp(it.out) } == true

    internal fun looksLikeHelp(out: String) =
        out.contains("usage:", ignoreCase = true) || out.contains("Available commands", ignoreCase = true) ||
            out.contains("Unknown command", ignoreCase = true)

    private fun run(
        args: Array<out String>,
        keepOutput: Boolean,
        timeoutMs: Long = TIMEOUT_MS,
    ): Result? {
        val proc =
            try {
                Runtime.getRuntime().exec(args)
            } catch (e: Exception) {
                Log.w(TAG, "couldn't run ${args.firstOrNull()}", e)
                return null
            }
        return try {
            val out = AtomicReference("")
            val readers =
                listOf(
                    reader(proc.inputStream) { if (keepOutput) out.set(it.bufferedReader().readText().trim()) else drain(it) },
                    reader(proc.errorStream, ::drain),
                )
            // Process.waitFor(timeout) needs Android 8.
            val waiter = Thread { runCatching { proc.waitFor() } }.apply { isDaemon = true; start() }
            waiter.join(timeoutMs)
            if (waiter.isAlive) {
                Log.w(TAG, "${args.take(3).joinToString(" ")} didn't finish in ${timeoutMs / 1000} s")
                return null
            }
            // A child left running in the background can keep the pipe open after the command ended.
            readers.forEach { it.join(READ_REST_MS) }
            Result(proc.exitValue(), out.get())
        } catch (e: Exception) {
            Log.w(TAG, "${args.firstOrNull()} failed", e)
            null
        } finally {
            proc.destroy()
        }
    }

    private const val READ_REST_MS = 2_000L

    private fun reader(
        stream: InputStream,
        read: (InputStream) -> Unit,
    ) = Thread { runCatching { stream.use(read) } }.apply {
        isDaemon = true
        start()
    }

    /** Throws a command's output away. ProcessBuilder.Redirect would do it, but needs Android 8. */
    fun discard(stream: InputStream) {
        reader(stream, ::drain)
    }

    private fun drain(stream: InputStream) {
        val buffer = ByteArray(8192)
        while (stream.read(buffer) >= 0) {
            // Thrown away.
        }
    }
}
