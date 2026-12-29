package rikka.shizuku.server

import android.os.ParcelFileDescriptor
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import rikka.shizuku.server.util.ArchiveVetting
import rikka.shizuku.server.util.ArchiveVetting.Type
import rikka.shizuku.server.util.TarReader
import rikka.shizuku.server.util.VettedArchive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Restoring a client's tar archive: BackupRestorePlus.restoreExternalData / restoreObbData and
 * ApkPatcher.restoreDataDir used to pipe the client's descriptor straight into `tar -x`. A
 * crafted archive (a symlink entry, then a file "below" it) then writes wherever the server
 * can. All of them, and StorageProxy.restoreTarDirectory, now go through [VettedArchive]:
 * staged, headers read by [TarReader], judged by [ArchiveVetting], and only then extracted.
 */
class VettedArchiveTest {

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    // ── a tar writer small enough to craft the archives no tool would produce ──

    private class Tar {
        private val out = ByteArrayOutputStream()

        fun entry(
            name: String,
            type: Char,
            data: ByteArray = ByteArray(0),
            link: String = "",
            prefix: String = "",
            magic: String = "ustar\u000000",
            declaredSize: Long = data.size.toLong(),
            breakChecksum: Boolean = false,
            sizeField: String = java.lang.Long.toOctalString(declaredSize).padStart(11, '0') + "\u0000",
        ): Tar {
            val h = ByteArray(512)
            fun put(s: String, at: Int, max: Int) {
                val b = s.toByteArray(Charsets.ISO_8859_1)
                require(b.size <= max) { "$s does not fit" }
                b.copyInto(h, at)
            }
            put(name, 0, 100)
            // A directory needs its x bit: without it a non-root tar (as on CI) cannot reach the files inside.
            put(if (type == '5') "0000755\u0000" else "0000644\u0000", 100, 8)
            put("0000000\u0000", 108, 8)
            put("0000000\u0000", 116, 8)
            put(sizeField, 124, 12)
            put("00000000000\u0000", 136, 12)
            h[156] = type.code.toByte()
            put(link, 157, 100)
            put(magic, 257, 8)
            put(prefix, 345, 155)
            var sum = 0
            for (i in h.indices) sum += if (i in 148..155) 32 else h[i].toInt() and 0xff
            if (breakChecksum) sum++
            put(Integer.toOctalString(sum).padStart(6, '0') + "\u0000 ", 148, 8)
            out.write(h)
            out.write(data)
            out.write(ByteArray((512 - data.size % 512) % 512))
            return this
        }

        fun file(name: String, content: String = "x") = entry(name, '0', content.toByteArray())
        fun dir(name: String) = entry(name, '5')
        fun symlink(name: String, target: String) = entry(name, '2', link = target)
        fun raw(bytes: ByteArray): Tar { out.write(bytes); return this }
        fun end(): Tar = raw(ByteArray(1024))

        fun bytes(): ByteArray = out.toByteArray()
        fun gzipped(): ByteArray = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(bytes()) } }.toByteArray()
    }

    private fun read(tar: Tar, maxExpanded: Long = 1 shl 20) = TarReader.read(ByteArrayInputStream(tar.bytes()), maxExpanded)

    private fun safe(tar: Tar): Boolean = read(tar)?.let { ArchiveVetting.isSafe(it) } ?: false

    // ── reading headers ──

    @Test
    fun `entries come back with their names and types in archive order`() {
        val entries = read(Tar().dir("./").file("./a.txt").symlink("./lib", "/data/app/x/lib").entry("hard", '1', link = "a.txt").end())
        assertNotNull(entries)
        assertEquals(listOf("./", "./a.txt", "./lib", "hard"), entries.map { it.name })
        assertEquals(listOf(Type.DIRECTORY, Type.FILE, Type.SYMLINK, Type.HARD_LINK), entries.map { it.type })
    }

    @Test
    fun `a GNU long name replaces the name of the entry after it`() {
        val long = "d/" + "n".repeat(150)
        val entries = read(Tar().entry("././@LongLink", 'L', (long + "\u0000").toByteArray()).file("truncated").file("next").end())
        assertEquals(listOf(long, "next"), entries?.map { it.name })
    }

    @Test
    fun `an entry with a ustar prefix is reported under both readings of its name`() {
        val entries = read(Tar().entry("file", '0', "x".toByteArray(), prefix = "some/dir").end())
        assertEquals(listOf("some/dir/file", "file"), entries?.map { it.name })
    }

    @Test
    fun `what tar implementations could read differently is refused`() {
        assertNull(read(Tar().entry("a", '0', "x".toByteArray(), breakChecksum = true).end()), "bad checksum")
        assertNull(read(Tar().file("a").end().file("after-the-end")), "data after the end marker")
        assertNull(read(Tar().entry("pax", 'x', "20 path=../escape\n".toByteArray()).file("a").end()), "pax rename")
        assertNull(read(Tar().entry("pax", 'x', "12 size=99\n".toByteArray()).file("a").end()), "pax size")
        assertNull(read(Tar().entry("link", '2', link = "/x", declaredSize = 512).raw(ByteArray(512)).end()), "link with data")
        assertNull(read(Tar().entry("file", '0', prefix = "p", magic = "ustar  \u0000").end()), "prefix without ustar")
        assertNull(read(Tar().entry("", '0').end()), "empty name")
        assertNull(read(Tar().entry("@LongLink", 'L', "name\u0000".toByteArray()).end()), "long name with no entry")
        assertNull(read(Tar().file("a").raw(ByteArray(100))), "torn block")
        assertNull(read(Tar().entry("a", '0', magic = "").end()), "no ustar magic")
        assertNull(read(Tar().entry("a", '0', "x".toByteArray(), sizeField = " 0000000001\u0000").end()), "size with a leading space")
        assertNull(read(Tar().entry("a", '0', ByteArray(10), declaredSize = 4096)), "data shorter than declared")
    }

    @Test
    fun `headers toybox would read as something else cannot smuggle entries past the check`() {
        // Without the magic toybox extracts the "long name" header as a file and takes the next
        // entry's own name, "escape/pwned"; a reader that honoured it would see "harmless".
        assertNull(
            read(
                Tar().symlink("escape", "/outside")
                    .entry("x", 'L', "harmless\u0000".toByteArray(), magic = "")
                    .file("escape/pwned").end(),
            ),
        )
        // toybox skips a header whose name field is empty without skipping its data, so the
        // data (here a whole forged entry) is read as headers.
        val forged = Tar().file("escape/pwned").bytes()
        assertNull(
            read(
                Tar().symlink("escape", "/outside")
                    .entry("@LongLink", 'L', "harmless\u0000".toByteArray())
                    .entry("", '0', forged).end(),
            ),
        )
    }

    @Test
    fun `a file or directory carrying a link target is refused, since toybox would hard-link it`() {
        // toybox links a regular-file entry with a link target to that target, and ignores its
        // size, so its data would be parsed as headers.
        assertNull(read(Tar().entry("x", '0', link = "/data/data/victim/databases/a.db").end()))
        assertNull(read(Tar().entry("d", '5', link = "/outside").end()))
        // A GNU long link name applies to whatever entry follows.
        assertNull(read(Tar().entry("././@LongLink", 'K', "/outside\u0000".toByteArray()).file("x").end()))
        assertNull(read(Tar().entry("././@LongLink", 'K', "/outside\u0000".toByteArray()).end()))
        // Before a symlink it is just that link's target.
        assertEquals(
            listOf("lib"),
            read(Tar().entry("././@LongLink", 'K', "/data/app/x/lib\u0000".toByteArray()).symlink("lib", "ignored").end())?.map { it.name },
        )
    }

    @Test
    fun `a NUL inside pax records cannot hide a path record`() {
        val records = "8 a=\u0000\u0000\u0000\n20 path=link/evil0\n".toByteArray(Charsets.ISO_8859_1)
        assertNull(read(Tar().entry("pax", 'x', records).file("x").end()))
    }

    @Test
    fun `an archive that unpacks past the cap is refused`() {
        val tar = Tar().file("a", "x".repeat(600)).file("b", "x".repeat(600)).end()
        assertNotNull(read(tar, maxExpanded = 1200))
        assertNull(read(tar, maxExpanded = 1199))
    }

    @Test
    fun `endless padding after the end marker is refused`() {
        assertNotNull(read(Tar().file("a").raw(ByteArray(20 * 512))))
        assertNull(read(Tar().file("a").raw(ByteArray(4096 * 512))))
    }

    // ── judging ──

    @Test
    fun `app data with its lib link is safe`() {
        assertTrue(safe(Tar().dir("./").symlink("./lib", "/data/app/~~x/pkg-1/lib/arm64").dir("./files/").file("./files/a").end()))
    }

    @Test
    fun `an entry written through a link is refused, in either order`() {
        assertFalse(safe(Tar().symlink("escape", "/data/data/com.victim").file("escape/shared_prefs/x.xml").end()))
        assertFalse(safe(Tar().file("escape/x").symlink("escape", "/data/data/com.victim").end()))
        assertFalse(safe(Tar().symlink("a", "/tmp").file("a").end()))
        assertFalse(safe(Tar().file("../outside").end()))
        assertFalse(safe(Tar().file("/etc/hosts").end()))
        assertFalse(safe(Tar().entry("hard", '1', link = "/data/data/com.victim/x").end()))
        assertFalse(safe(Tar().entry("dev", '3').end()))
        assertFalse(safe(Tar().entry("fifo", '6').end()))
    }

    @Test
    fun `a link hidden behind a ustar prefix is still seen`() {
        // Read with the prefix the link is "p/escape"; read without it, "escape".
        assertFalse(safe(Tar().entry("escape", '2', link = "/outside", prefix = "p").file("escape/pwned").end()))
        assertFalse(safe(Tar().entry("escape", '2', link = "/outside", prefix = "p").file("p/escape/pwned").end()))
    }

    @Test
    fun `a line break in a name cannot hide the link, as it could in a tar listing`() {
        // `tar -t` prints this link as two lines, "s" and "dx": the listing shows a link "s" and
        // something starting with "d", and the file below never appears to be under a link.
        assertFalse(safe(Tar().symlink("s\ndx", "/outside").file("s\ndx/pwned").end()))
    }

    // ── staging and extracting, with the host's tar ──

    private fun hasTar() = runCatching { ProcessBuilder("tar", "--version").start().waitFor() == 0 }.getOrDefault(false)

    private fun extract(bytes: ByteArray, dest: File, staging: File, maxStaged: Long = 1 shl 20, source: InputStream = ByteArrayInputStream(bytes)) =
        VettedArchive.extract(source, dest.path, null, "test", staging, maxStaged, 1 shl 20)

    @Test
    fun `a clean archive is extracted, gzipped or not, and nothing stays in the staging folder`(@TempDir tmp: File) {
        assumeTrue(hasTar())
        val staging = File(tmp, "staging").apply { mkdirs() }
        val tar = Tar().dir("files/").file("files/a.txt", "hello").end()

        val gz = File(tmp, "gz")
        assertTrue(extract(tar.gzipped(), gz, staging))
        assertEquals("hello", File(gz, "files/a.txt").readText())

        val plain = File(tmp, "plain")
        assertTrue(extract(tar.bytes(), plain, staging))
        assertEquals("hello", File(plain, "files/a.txt").readText())

        assertEquals(emptyList(), staging.list()!!.toList())
    }

    @Test
    fun `an archive made by the host's own tar round-trips, long names and links included`(@TempDir tmp: File) {
        assumeTrue(hasTar())
        val staging = File(tmp, "staging").apply { mkdirs() }
        val src = File(tmp, "src").apply { mkdirs() }
        val deep = File(src, "d".repeat(60) + "/" + "e".repeat(60) + "/" + "f".repeat(60)).apply { mkdirs() }
        File(deep, "long.txt").writeText("deep")
        File(src, "a.txt").writeText("hello")
        java.nio.file.Files.createSymbolicLink(File(src, "lib").toPath(), File("/nonexistent/lib/arm64").toPath())
        val archive = File(tmp, "made.tar.gz")
        assertEquals(0, ProcessBuilder("tar", "-czf", archive.path, "-C", src.path, ".").inheritIO().start().waitFor())

        val dest = File(tmp, "dest")
        assertTrue(extract(archive.readBytes(), dest, staging))

        assertEquals("hello", File(dest, "a.txt").readText())
        assertEquals("deep", File(dest, deep.relativeTo(src).path + "/long.txt").readText())
        // The link passed the check and reached tar; whether tar recreates a dangling absolute
        // link is its business (some hardened builds store it as a file).
        assertTrue(java.nio.file.Files.exists(File(dest, "lib").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun `an archive that writes through a link extracts nothing at all`(@TempDir tmp: File) {
        assumeTrue(hasTar())
        val staging = File(tmp, "staging").apply { mkdirs() }
        val outside = File(tmp, "outside").apply { mkdirs() }
        val dest = File(tmp, "dest").apply { mkdirs() }
        val tar = Tar().file("innocent.txt").symlink("escape", outside.path).file("escape/pwned").end()

        assertFalse(extract(tar.gzipped(), dest, staging))

        assertEquals(emptyList(), outside.list()!!.toList(), "nothing written through the link")
        assertEquals(emptyList(), dest.list()!!.toList(), "not even the entries before it")
        assertEquals(emptyList(), staging.list()!!.toList())
    }

    @Test
    fun `an archive over the size cap is refused and not left behind`(@TempDir tmp: File) {
        val staging = File(tmp, "staging").apply { mkdirs() }
        val dest = File(tmp, "dest")
        val bytes = Tar().file("a", "x".repeat(5000)).end().bytes()

        assertFalse(extract(bytes, dest, staging, maxStaged = 4096))

        assertFalse(dest.exists())
        assertEquals(emptyList(), staging.list()!!.toList())
    }

    @Test
    fun `a staged APK has no name in the shared folder and reads back whole`(@TempDir tmp: File) {
        val apk = ByteArray(200_000) { (it % 251).toByte() }
        VettedArchive.stageUnlinked(ByteArrayInputStream(apk), tmp).use { staged ->
            assertEquals(0, tmp.list()!!.size)
            assertEquals(apk.size.toLong(), staged.size())
            assertTrue(apk.contentEquals(java.nio.channels.Channels.newInputStream(staged).readBytes()))
        }
    }

    @Test
    fun `a staged APK that never ends is refused`(@TempDir tmp: File) {
        val endless = object : java.io.InputStream() {
            override fun read() = 0
        }
        assertTrue(runCatching { VettedArchive.stageUnlinked(endless, tmp, maxBytes = 100_000) }.isFailure)
        assertEquals(0, tmp.list()!!.size)
    }

    @Test
    fun `the client's stream is closed whether or not the archive is accepted`(@TempDir tmp: File) {
        val staging = File(tmp, "staging").apply { mkdirs() }
        var closed = 0
        val source = object : ByteArrayInputStream(Tar().file("../escape").end().bytes()) {
            override fun close() { closed++ }
        }
        assertFalse(extract(ByteArray(0), File(tmp, "dest"), staging, source = source))
        assertEquals(1, closed)
    }

    @Test
    fun `something that is not a tar archive is refused`(@TempDir tmp: File) {
        val staging = File(tmp, "staging").apply { mkdirs() }
        assertFalse(extract("not a tar archive".toByteArray(), File(tmp, "dest"), staging))
        assertFalse(extract(byteArrayOf(0x1f, 0x8b.toByte(), 1, 2, 3), File(tmp, "dest"), staging))
        assertEquals(emptyList(), staging.list()!!.toList())
    }

    // ── the three entry points hand the descriptor to VettedArchive and run no tar themselves ──

    private fun mockExtraction(): ParcelFileDescriptor {
        mockkObject(VettedArchive)
        every { VettedArchive.extract(any<ParcelFileDescriptor>(), any(), any(), any()) } returns true
        return mockk(relaxed = true)
    }

    @Test
    @Timeout(30)
    fun `restoreExternalData goes through the checked extraction`() {
        val pfd = mockExtraction()
        assertTrue(BackupRestorePlusImpl { true }.restoreExternalData("com.example.app", pfd))
        verify(exactly = 1) { VettedArchive.extract(pfd, "/sdcard/Android/data/com.example.app", null, any()) }
    }

    @Test
    @Timeout(30)
    fun `restoreObbData goes through the checked extraction`() {
        val pfd = mockExtraction()
        assertTrue(BackupRestorePlusImpl { true }.restoreObbData("com.example.app", pfd))
        verify(exactly = 1) { VettedArchive.extract(pfd, "/sdcard/Android/obb/com.example.app", null, any()) }
    }

    @Test
    @Timeout(30)
    fun `ApkPatcher restoreDataDir goes through the checked extraction, as the app`() {
        val pfd = mockExtraction()
        val patcher = ApkPatcherImpl({ true }, { true })
        val sessions = ApkPatcherImpl::class.java.getDeclaredField("sessions").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (sessions.get(patcher) as MutableMap<String, List<String>>)["com.example.app"] = listOf("/nonexistent/base.apk")

        assertTrue(patcher.restoreDataDir("com.example.app", pfd))
        verify(exactly = 1) { VettedArchive.extract(pfd, "/data/data/com.example.app", "com.example.app", any()) }
    }
}
