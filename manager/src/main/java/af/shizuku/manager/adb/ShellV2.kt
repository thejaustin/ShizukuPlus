package af.shizuku.manager.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An adb `shell:` destination: `shell:cmd`, or `shell,v2,TERM=xterm,raw:cmd` from newer clients. */
internal data class ShellRequest(
    val command: String,
    val v2: Boolean,
) {
    companion object {
        /** Null when [destination] is some other service (sync:, exec:, tcp:...). */
        fun parse(destination: String): ShellRequest? {
            val service = destination.substringBefore(':', missingDelimiterValue = "")
            val parts = service.split(',')
            if (parts.first() != "shell") return null
            return ShellRequest(destination.substringAfter(':'), "v2" in parts.drop(1))
        }
    }
}

/**
 * adb's shell protocol v2: the stream is split into packets (id, little-endian length, payload), so
 * stderr stays separate and the exit code reaches the client. Plain `shell:` has no room for either.
 */
internal object ShellV2 {
    const val ID_STDIN = 0
    const val ID_STDOUT = 1
    const val ID_STDERR = 2
    const val ID_EXIT = 3
    const val ID_CLOSE_STDIN = 4

    const val HEADER_LENGTH = 5
    private const val MAX_PACKET_LENGTH = 1024 * 1024

    fun packet(
        id: Int,
        data: ByteArray,
        length: Int = data.size,
    ): ByteArray =
        ByteBuffer
            .allocate(HEADER_LENGTH + length)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(id.toByte())
            .putInt(length)
            .put(data, 0, length)
            .array()

    fun exitPacket(code: Int): ByteArray = packet(ID_EXIT, byteArrayOf(code.toByte()))

    /** Reassembles packets; one can be split over several WRTE messages, or share one. */
    class Decoder {
        private var pending = ByteArray(0)

        fun feed(
            chunk: ByteArray,
            onPacket: (id: Int, data: ByteArray) -> Unit,
        ) {
            pending += chunk
            var offset = 0
            while (pending.size - offset >= HEADER_LENGTH) {
                val header = ByteBuffer.wrap(pending, offset, HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
                val id = header.get().toInt()
                val length = header.int
                if (length !in 0..MAX_PACKET_LENGTH) throw java.io.IOException("Bad shell packet length $length")
                val start = offset + HEADER_LENGTH
                if (pending.size - start < length) break
                onPacket(id, pending.copyOfRange(start, start + length))
                offset = start + length
            }
            pending = pending.copyOfRange(offset, pending.size)
        }
    }
}
