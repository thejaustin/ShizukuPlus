package af.shizuku.manager.dhizuku

import android.os.Binder
import android.os.ParcelFileDescriptor
import com.rosan.dhizuku.aidl.IDhizukuRemoteProcess
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The server side of Dhizuku.newProcess(): a child of this app, usable only by [ownerUid]. */
internal class DhizukuRemoteProcess(
    private val process: Process,
    val ownerUid: Int,
) : IDhizukuRemoteProcess.Stub() {
    private val handedOut = mutableSetOf<String>()

    private fun enforceOwner() {
        if (Binder.getCallingUid() != ownerUid) throw SecurityException("Not your process")
    }

    // Each stream is handed out once: the reply closes our end of the pipe, and a second pump
    // would split the data. Dhizuku-API keeps the first one it gets.
    @Synchronized
    private fun once(name: String) {
        enforceOwner()
        check(handedOut.add(name)) { "$name already taken" }
    }

    override fun getOutputStream(): ParcelFileDescriptor {
        once("stdin")
        val (read, write) = ParcelFileDescriptor.createPipe()
        pump(ParcelFileDescriptor.AutoCloseInputStream(read), process.outputStream)
        return write
    }

    override fun getInputStream(): ParcelFileDescriptor {
        once("stdout")
        return readable(process.inputStream)
    }

    override fun getErrorStream(): ParcelFileDescriptor {
        once("stderr")
        return readable(process.errorStream)
    }

    private fun readable(source: InputStream): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe()
        pump(source, ParcelFileDescriptor.AutoCloseOutputStream(write))
        return read
    }

    private fun pump(
        from: InputStream,
        to: OutputStream,
    ) {
        thread(name = "DhizukuProcessPipe", isDaemon = true) {
            runCatching {
                from.use { input ->
                    to.use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val length = input.read(buffer)
                            if (length < 0) break
                            output.write(buffer, 0, length)
                            output.flush()
                        }
                    }
                }
            }
        }
    }

    private fun exitCodeOrNull(): Int? =
        try {
            process.exitValue()
        } catch (_: IllegalThreadStateException) {
            null
        }

    override fun exitValue(): Int {
        enforceOwner()
        return process.exitValue()
    }

    override fun destroy() {
        enforceOwner()
        kill()
    }

    fun kill() = process.destroy()

    fun waitForExit(): Int = process.waitFor()

    override fun alive(): Boolean {
        enforceOwner()
        return exitCodeOrNull() == null
    }

    override fun waitFor(): Int {
        enforceOwner()
        return process.waitFor()
    }

    // Process.waitFor(timeout) needs API 26.
    override fun waitForTimeout(
        timeout: Long,
        unit: String?,
    ): Boolean {
        enforceOwner()
        val nanos = TimeUnit.valueOf(requireNotNull(unit)).toNanos(timeout)
        val start = System.nanoTime()
        while (exitCodeOrNull() == null) {
            if (System.nanoTime() - start >= nanos) return false
            Thread.sleep(20)
        }
        return true
    }
}
