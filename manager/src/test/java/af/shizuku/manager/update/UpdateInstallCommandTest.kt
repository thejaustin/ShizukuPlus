package af.shizuku.manager.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A silent update through Shizuku never stages the APK at a fixed shared path: /data/local/tmp is
 * writable by the shell uid, which every Shizuku-authorised app can run as, so a file planted
 * there could be swapped before pm reads it. pm reads the verified APK on stdin.
 */
class UpdateInstallCommandTest {
    @Test
    fun `shizuku install streams the APK into pm on stdin`() {
        val command = UpdateManager.stdinInstallCommand(1_234_567L, userId = 0)
        assertEquals("pm install --user 0 -r -d -S 1234567 2>&1; echo EXIT:\$?", command)
    }

    @Test
    fun `a copy in a profile updates only itself`() {
        val command = UpdateManager.stdinInstallCommand(1L, userId = 999)
        assertTrue(command, command.contains("--user 999 "))
    }

    @Test
    fun `the install command names no shared temp path and stages no file`() {
        val command = UpdateManager.stdinInstallCommand(1L, userId = 0)
        assertFalse(command, command.contains("/data/local/tmp"))
        assertFalse(command, command.contains("cat "))
        assertFalse(command, command.contains("chmod"))
    }
}
