package af.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/** Bundled APKs reach pm on stdin, never through a file in shell-writable /data/local/tmp. */
class BundledApkInstallCommandTest {
    @Test
    fun `the bundled install streams into pm and stages no file`() {
        val command = BundledApkInstaller.installCommand(1_234L, userId = 10)
        assertEquals("pm install --user 10 -r -S 1234 2>&1; echo EXIT:\$?", command)
    }
}
