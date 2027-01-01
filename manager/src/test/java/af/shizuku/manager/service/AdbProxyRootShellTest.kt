package af.shizuku.manager.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Root fallback uses libsu Shell.cmd(String...), which sends every string as a separate command
 * line. Command argv must stay one shell-quoted line so stop adbd does not run bare stop.
 */
class AdbProxyRootShellTest {
    @Test
    fun argvStaysOneShellCommandLine() {
        assertEquals("'stop' 'adbd'", buildRootShellCommand(arrayOf("stop", "adbd")))
        assertEquals(
            "'setprop' 'ctl.restart' 'adbd'",
            buildRootShellCommand(arrayOf("setprop", "ctl.restart", "adbd")),
        )
    }

    @Test
    fun emptyAndQuotedArgumentsRemainSingleArguments() {
        assertEquals(
            "'setprop' 'persist.adb.tcp.port' ''",
            buildRootShellCommand(arrayOf("setprop", "persist.adb.tcp.port", "")),
        )
        assertEquals(
            "'printf' '%s' 'a'\\''b'",
            buildRootShellCommand(arrayOf("printf", "%s", "a'b")),
        )
    }
}
