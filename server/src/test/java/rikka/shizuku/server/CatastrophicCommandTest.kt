package rikka.shizuku.server

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatastrophicCommandTest {
    private fun blocked(vararg cmd: String) = ShizukuService.isCatastrophicCommand(arrayOf(*cmd))

    @Test
    fun `text that happens to contain mkfs runs`() {
        // SHIZUKUPLUS-EW
        assertFalse(blocked("sh", "-c", "echo 'JZdZQk0dmkfsfhEVp+'"))
        assertFalse(blocked("sh", "-c", "printf '%s' 'AAmke2fsBB' > /sdcard/a"))
        assertFalse(blocked("ls", "/data/local/tmp"))
    }

    @Test
    fun `formatting a partition stays blocked however it is written`() {
        assertTrue(blocked("mkfs.ext4", "/dev/block/sda1"))
        assertTrue(blocked("/system/bin/mke2fs", "-t", "ext4", "/dev/block/sda1"))
        assertTrue(blocked("sh", "-c", "sync;mkfs.f2fs /dev/block/sda1"))
        assertTrue(blocked("sh", "-c", "busybox 'mkfs' /dev/block/sda1"))
        assertTrue(blocked("rm", "-rf", "/data"))
    }
}
