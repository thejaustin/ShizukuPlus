package af.shizuku.manager.update

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * A silent update through Shizuku never stages the APK at a fixed shared path: /data/local/tmp is
 * writable by the shell uid, which every Shizuku-authorised app can run as, so a file planted
 * there could be swapped before pm reads it. pm reads the verified APK on stdin.
 */
class UpdateInstallCommandTest {
    @Test
    fun `shizuku install streams the APK into pm on stdin`() {
        assertArrayEquals(
            arrayOf("pm", "install", "-r", "-S", "1234567"),
            UpdateManager.stdinInstallCommand(1_234_567L),
        )
    }
}
