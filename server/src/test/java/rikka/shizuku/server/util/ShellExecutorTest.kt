package rikka.shizuku.server.util

import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellExecutorTest {
    @Test
    fun `lots of output on either stream doesn't block`() {
        assertTimeoutPreemptively(Duration.ofSeconds(30)) {
            val loop = "i=0; while [ \$i -lt 4000 ]; do echo 0123456789012345678901234567890123456789"
            assertTrue(ShellExecutor.execBool("sh", "-c", "$loop >&2; i=\$((i+1)); done"))
            assertEquals(3, ShellExecutor.execCode("sh", "-c", "$loop; i=\$((i+1)); done; exit 3"))
            assertEquals(4000, ShellExecutor.exec("sh", "-c", "$loop; i=\$((i+1)); done").lines().size)
        }
    }

    @Test
    fun `a missing command is a failure, not a crash`() {
        assertFalse(ShellExecutor.execBool("no-such-command-here"))
        assertEquals(-1, ShellExecutor.execCode("no-such-command-here"))
        assertEquals("", ShellExecutor.exec("no-such-command-here"))
    }

    @Test
    fun `help text with exit code 0 is not success`() {
        assertFalse(ShellExecutor.execKnown("echo", "Available commands:"))
        assertTrue(ShellExecutor.execKnown("true"))
    }
}
