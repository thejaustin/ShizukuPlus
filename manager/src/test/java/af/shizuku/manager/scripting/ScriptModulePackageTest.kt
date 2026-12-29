package af.shizuku.manager.scripting

import af.shizuku.manager.scripting.ModuleRefusedException.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ScriptModulePackageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val prop = "id=demo_module\nname=Demo\nversion=1.2\nversionCode=3\nauthor=Someone\ndescription=a=b\n"

    private fun zip(vararg entries: Pair<String, String>): File =
        tmp.newFile().also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                entries.forEach { (name, text) ->
                    z.putNextEntry(ZipEntry(name))
                    z.write(text.toByteArray())
                }
            }
        }

    private fun refusal(
        file: File,
        max: Long = 1_000_000,
    ): Reason = assertThrows(ModuleRefusedException::class.java) { ScriptModulePackage.unpack(file, tmp.newFolder(), max) }.reason

    @Test
    fun `a module is unpacked and described`() {
        val dir = tmp.newFolder()
        val info =
            ScriptModulePackage.unpack(
                zip("module.prop" to "\uFEFF# note\r\n" + prop.replace("\n", "\r\n"), "lib/" to "", "lib/a.sh" to "echo a", "action.sh" to "id", "webui/index.html" to "x"),
                dir,
            )
        assertEquals(ScriptModuleInfo("demo_module", "Demo", "1.2", 3, "Someone", "a=b", "action.sh", false, true), info)
        assertEquals("echo a", File(dir, "lib/a.sh").readText())
    }

    @Test
    fun `an action outside the module or missing from it is no action`() {
        fun action(line: String) = ScriptModulePackage.unpack(zip("module.prop" to prop + line, "run/me.sh" to "id"), tmp.newFolder()).action
        assertEquals("run/me.sh", action("action=run/me.sh"))
        assertNull(action("action=../../me.sh"))
        assertNull(action("action=/system/bin/sh"))
        assertNull(action(""))
    }

    @Test
    fun `files that aren't modules are refused with the right reason`() {
        assertEquals(Reason.NOT_A_ZIP, refusal(tmp.newFile().apply { writeText("hello") }))
        assertEquals(Reason.NO_MODULE_PROP, refusal(zip("readme.txt" to "x")))
        assertEquals(Reason.NESTED, refusal(zip("repo-main/module.prop" to prop)))
        assertEquals(Reason.BAD_PROP, refusal(zip("module.prop" to "name=No id")))
        assertEquals(Reason.BAD_PROP, refusal(zip("module.prop" to "id=../evil")))
        assertEquals(Reason.BAD_PROP, refusal(zip("module.prop" to "id=a b; rm")))
    }

    @Test
    fun `paths that leave the module folder are refused and write nothing outside`() {
        val out = File(tmp.root, "evil.sh")
        for (name in listOf("../evil.sh", "a/../../evil.sh", "/evil.sh", "a\\..\\evil.sh", "a//b", "./x", "a\nb")) {
            assertEquals(name, Reason.UNSAFE_PATH, refusal(zip("module.prop" to prop, name to "x")))
        }
        assertFalse(out.exists())
    }

    @Test
    fun `a file can't replace another or hide behind a folder of the same name`() {
        assertEquals(Reason.UNSAFE_PATH, refusal(zip("module.prop" to prop, "a" to "x", "a/b" to "y")))
        assertEquals(Reason.UNSAFE_PATH, refusal(zip("module.prop" to prop, "a/b" to "y", "a" to "x")))
    }

    @Test
    fun `too much data or too many files is refused`() {
        assertEquals(Reason.TOO_BIG, refusal(zip("module.prop" to prop, "big" to "x".repeat(5000)), 4000))
        val many = Array(ScriptModulePackage.MAX_ENTRIES + 1) { "f$it" to "" }
        assertEquals(Reason.TOO_BIG, refusal(zip("module.prop" to prop, *many)))
    }

    @Test
    fun `the digest follows content and paths`() {
        val dir = tmp.newFolder()
        File(dir, "a").writeText("1")
        val first = ScriptModulePackage.digest(dir)
        assertEquals(first, ScriptModulePackage.digest(dir))
        File(dir, "a").writeText("2")
        val second = ScriptModulePackage.digest(dir)
        assertNotEquals(first, second)
        File(dir, "a").renameTo(File(dir, "b"))
        assertNotEquals(second, ScriptModulePackage.digest(dir))
    }

    @Test
    fun `the tar stream unpacks to the same files`() {
        val dir = tmp.newFolder()
        val long = "deep/".repeat(30) + "é.sh"
        File(dir, "action.sh").writeText("id")
        File(dir, "empty").writeText("")
        File(dir, "exact").writeText("x".repeat(512))
        File(dir, long).apply { parentFile!!.mkdirs() }.writeText("long name")
        val tar = tmp.newFile()
        tar.outputStream().use { ScriptModulePackage.writeTar(dir, it) }
        val out = tmp.newFolder()
        val p = runCatching { ProcessBuilder("tar", "-xf", tar.path, "-C", out.path).redirectErrorStream(true).start() }.getOrNull()
        assumeNotNull("no tar on this machine", p)
        p!!
        val said = p.inputStream.bufferedReader().readText()
        assertEquals(said, 0, p.waitFor())
        assertEquals(ScriptModulePackage.digest(dir), ScriptModulePackage.digest(out))
    }

    @Test
    fun `a diff shows changed lines with a little around them`() {
        val old = (1..20).joinToString("\n") { "line $it" }
        val new = old.replace("line 10", "rm -rf /").replace("line 20", "line 20\nadded")
        assertEquals("…\n  line 8\n  line 9\n- line 10\n+ rm -rf /\n  line 11\n  line 12\n…\n  line 19\n  line 20\n+ added", ScriptModulePackage.diff(old, new))
        assertEquals("  a\n- a\n  b", ScriptModulePackage.diff("a\na\nb", "a\nb"))
        assertTrue(ScriptModulePackage.diff("", "x").contains("+ x"))
    }
}
