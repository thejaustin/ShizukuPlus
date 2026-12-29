package af.shizuku.manager.plugin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AddOnPackageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fixtures = File("src/test/resources/plugin-signing")
    private val bundle = File(fixtures, "artifact.bin").readBytes()
    private val entry = File(fixtures, "manifest-entry.json").readText()
    private val manifest = """{"plugins":[$entry]}"""

    private fun zip(vararg entries: Pair<String, ByteArray>): File =
        tmp.newFile().also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                entries.forEach { (name, data) ->
                    z.putNextEntry(ZipEntry(name))
                    z.write(data)
                }
            }
        }

    private fun read(
        file: File,
        out: File = tmp.newFile(),
        max: Long = 1024 * 1024,
    ) = AddOnPackage.read(file, out, max)

    @Test
    fun `a signed package gives back its description and the exact bundle`() {
        val out = tmp.newFile()
        val d = read(zip("plugins.json" to manifest.toByteArray(), "plugin.spp" to bundle), out)!!
        assertArrayEquals(bundle, out.readBytes())
        assertEquals(PluginSignatureVerifier.sha256Hex(out), d.sha256)
    }

    @Test
    fun `other files are not add-ons`() {
        assertNull(read(tmp.newFile().apply { writeText("hello") }))
        assertNull(read(zip("classes.dex" to bundle)))
        assertNull(read(zip("plugins.json" to manifest.toByteArray())))
        assertNull(read(zip("plugins.json" to "not json".toByteArray(), "plugin.spp" to bundle)))
        assertNull(read(zip("plugins.json" to """{"plugins":[$entry,$entry]}""".toByteArray(), "plugin.spp" to bundle)))
    }

    @Test
    fun `an oversized bundle is stopped while unpacking`() {
        val file = zip("plugins.json" to manifest.toByteArray(), "plugin.spp" to ByteArray(100_000))
        assertThrows(java.io.IOException::class.java) { read(file, max = 50_000) }
    }
}
