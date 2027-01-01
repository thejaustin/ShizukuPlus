package af.shizuku.manager.adb

import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * An idle connection to adbd that shows whether that adbd is still the same process. A USB mode
 * switch restarts adbd and takes a server it has just started down with it, without a word to us.
 */
class AdbdWatch private constructor(
    private val socket: Socket,
) : Closeable {
    /** Whether the adbd this was opened on has gone. May block for a few milliseconds. */
    fun isGone(): Boolean =
        try {
            // adbd says nothing before we do, so anything but a timeout means it closed.
            socket.getInputStream().read() < 0
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 600
        private const val READ_TIMEOUT_MS = 5

        /** Null when nothing answers on [port]. Call off the main thread. */
        fun open(port: Int): AdbdWatch? {
            val socket = Socket()
            return try {
                socket.connect(InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = READ_TIMEOUT_MS
                AdbdWatch(socket)
            } catch (_: IOException) {
                runCatching { socket.close() }
                null
            }
        }
    }
}
