package af.shizuku.manager.adb

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ShellV2Test {
    private fun decode(vararg chunks: ByteArray): List<Pair<Int, String>> {
        val packets = mutableListOf<Pair<Int, String>>()
        val decoder = ShellV2.Decoder()
        chunks.forEach { chunk -> decoder.feed(chunk) { id, data -> packets += id to String(data) } }
        return packets
    }

    @Test
    fun parsesOldAndNewShellDestinations() {
        assertEquals(ShellRequest("id", v2 = false), ShellRequest.parse("shell:id"))
        assertEquals(ShellRequest("", v2 = false), ShellRequest.parse("shell:"))
        assertEquals(ShellRequest("id", v2 = true), ShellRequest.parse("shell,v2,raw:id"))
        assertEquals(
            ShellRequest("echo a:b,v2", v2 = true),
            ShellRequest.parse("shell,v2,TERM=xterm-256color,raw:echo a:b,v2"),
        )
        assertEquals(ShellRequest("echo v2", v2 = false), ShellRequest.parse("shell,raw:echo v2"))
    }

    @Test
    fun otherServicesAreNotShell() {
        listOf("sync:", "exec:id", "shellx:id", "tcp:80", "shell", "").forEach { assertNull(ShellRequest.parse(it), it) }
    }

    @Test
    fun exitPacketCarriesTheCode() {
        assertArrayEquals(byteArrayOf(3, 1, 0, 0, 0, 3), ShellV2.exitPacket(3))
        assertArrayEquals(byteArrayOf(3, 1, 0, 0, 0, -1), ShellV2.exitPacket(255))
    }

    @Test
    fun packetTakesOnlyTheGivenLength() {
        assertArrayEquals(byteArrayOf(1, 2, 0, 0, 0, 7, 8), ShellV2.packet(ShellV2.ID_STDOUT, byteArrayOf(7, 8, 9), 2))
    }

    @Test
    fun decodesPacketsSplitAtEveryByte() {
        val stream = ShellV2.packet(ShellV2.ID_STDIN, "hello".toByteArray()) + ShellV2.packet(ShellV2.ID_CLOSE_STDIN, ByteArray(0))
        val expected = listOf(ShellV2.ID_STDIN to "hello", ShellV2.ID_CLOSE_STDIN to "")
        assertEquals(expected, decode(stream))
        assertEquals(expected, decode(*stream.map { byteArrayOf(it) }.toTypedArray()))
    }

    @Test
    fun absurdLengthIsRejected() {
        assertThrows(java.io.IOException::class.java) { decode(byteArrayOf(0, -1, -1, -1, -1)) }
        assertThrows(java.io.IOException::class.java) { decode(byteArrayOf(0, -1, -1, -1, 127)) }
    }
}
