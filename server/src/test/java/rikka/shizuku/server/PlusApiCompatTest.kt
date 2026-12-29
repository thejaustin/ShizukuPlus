package rikka.shizuku.server

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import rikka.shizuku.server.util.ShellExecutor

class PlusApiCompatTest {
    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `only the reject-metered bit counts as restricted`() {
        assertFalse(NetworkGovernorPlusImpl.isRestrictedPolicy(0))
        assertTrue(NetworkGovernorPlusImpl.isRestrictedPolicy(1))
        // 4 is "allow metered background", the opposite of a restriction.
        assertFalse(NetworkGovernorPlusImpl.isRestrictedPolicy(4))
        assertTrue(NetworkGovernorPlusImpl.isRestrictedPolicy(5))
    }

    @Test
    fun `content queries name the caller's user and use no count option`() {
        mockkObject(ShellExecutor)
        val commands = mutableListOf<List<String>>()
        every { ShellExecutor.exec(*anyVararg()) } answers {
            @Suppress("UNCHECKED_CAST")
            commands += (args[0] as Array<String>).toList()
            ""
        }
        val source = PrivilegedDataSourceImpl { true }
        source.getSmsMessages("inbox", 5)
        source.getContacts(5)
        source.getCallLog(5)
        source.getCalendarEvents(5)

        assertEquals(4, commands.size)
        for (command in commands) {
            assertEquals("0", command[command.indexOf("--user") + 1])
            assertFalse("--count" in command)
        }
    }

    @Test
    fun `diskstats sizes are read from the parallel arrays`() {
        val dump = """
            Package Names: ["com.a","com.b"]
            App Sizes: [1,2]
            App Data Sizes: [3,4]
            Cache Sizes: [5,6]
        """.trimIndent()
        assertArrayEquals(longArrayOf(2, 4, 6), BackupRestorePlusImpl.parseDiskStats(dump, "com.b"))
        assertNull(BackupRestorePlusImpl.parseDiskStats(dump, "com.c"))
        assertNull(BackupRestorePlusImpl.parseDiskStats("", "com.a"))
    }

    @Test
    fun `the account dump is cut to one user`() {
        val dump = """
            User UserInfo{0:Owner:c13}:
              Account {name=owner@example.com, type=t}
            User UserInfo{10:Work:30}:
              Account {name=work@example.com, type=t}
        """.trimIndent()
        val work = PrivilegedDataSourceImpl.accountsSectionForUser(dump, 10)
        assertTrue("work@example.com" in work)
        assertFalse("owner@example.com" in work)
        val owner = PrivilegedDataSourceImpl.accountsSectionForUser(dump, 0)
        assertTrue("owner@example.com" in owner)
        assertFalse("work@example.com" in owner)
        assertEquals("", PrivilegedDataSourceImpl.accountsSectionForUser(dump, 1))
    }

    @Test
    fun `shared storage roots are recognised but app folders are not`() {
        listOf(
            "/storage/emulated", "/storage/emulated/0", "/sdcard", "/storage/emulated/10/Android",
            "/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb",
            "/storage/emulated/0/android/MEDIA",
            "/storage/1A2B-3C4D", "/storage/1A2B-3C4D/Android/data", "/data/media/0/Android/data", "/data/media",
        ).forEach { assertTrue(it, StorageProxyImpl.isStorageRoot(it)) }
        listOf(
            "/storage/emulated/0/Android/data/com.a", "/storage/emulated/0/Android/obb/com.a/main.obb",
            "/storage/emulated/0/Download", "/storage/1A2B-3C4D/Android/data/com.a", "/data/media/0/Android/obb/com.a",
        ).forEach { assertFalse(it, StorageProxyImpl.isStorageRoot(it)) }
    }
}
