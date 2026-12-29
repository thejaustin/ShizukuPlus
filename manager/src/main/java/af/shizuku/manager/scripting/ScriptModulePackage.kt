package af.shizuku.manager.scripting

import af.shizuku.manager.plugin.AddOnPackage
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** What a script module says about itself in `module.prop`. */
data class ScriptModuleInfo(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Long,
    val author: String,
    val description: String,
    /** The script behind "Run action", relative to the module folder. Null when it has none. */
    val action: String?,
    val hasService: Boolean,
    val hasWebUi: Boolean,
)

/** The file can't be installed as a module. */
class ModuleRefusedException(
    val reason: Reason,
) : IOException(reason.name) {
    enum class Reason { NOT_A_ZIP, NO_MODULE_PROP, NESTED, BAD_PROP, UNSAFE_PATH, TOO_BIG }
}

/**
 * Reads the ADB-module ZIP format shared by Shevery, Nightzuku and Shizuku-Next: `module.prop` at the
 * top, plus optional `action.sh`, `service.sh` and a web page. Everything in the file is untrusted.
 */
object ScriptModulePackage {
    const val MODULE_PROP = "module.prop"
    const val SERVICE = "service.sh"
    const val MAX_ENTRIES = 2048
    const val MAX_BYTES = 200L * 1024 * 1024
    private const val MAX_PROP_BYTES = 64L * 1024
    private const val TAR_BLOCK = 512

    private val ID = Regex("[A-Za-z][A-Za-z0-9._-]{1,63}")
    private val WEB_FOLDERS = listOf("webroot", "webui", "web")

    /** Unpacks [zip] into the empty folder [dest] and returns what it is, or throws [ModuleRefusedException]. */
    fun unpack(
        zip: File,
        dest: File,
        maxBytes: Long = MAX_BYTES,
    ): ScriptModuleInfo {
        try {
            ZipFile(zip).use { z ->
                if (z.size() > MAX_ENTRIES) refuse(ModuleRefusedException.Reason.TOO_BIG)
                val entries = z.entries().toList()
                if (entries.none { it.name == MODULE_PROP }) {
                    // GitHub's "download source" ZIPs wrap everything in one folder.
                    val nested = entries.any { it.name.endsWith("/$MODULE_PROP") }
                    refuse(if (nested) ModuleRefusedException.Reason.NESTED else ModuleRefusedException.Reason.NO_MODULE_PROP)
                }
                var left = maxBytes
                for (entry in entries) {
                    val path = safePath(entry.name.removeSuffix("/")) ?: refuse(ModuleRefusedException.Reason.UNSAFE_PATH)
                    val target = File(dest, path)
                    if (entry.isDirectory) {
                        if (!target.isDirectory && !target.mkdirs()) refuse(ModuleRefusedException.Reason.UNSAFE_PATH)
                        continue
                    }
                    // The same path twice could show one script for review and run another.
                    if (target.exists()) refuse(ModuleRefusedException.Reason.UNSAFE_PATH)
                    val parent = target.parentFile
                    if (parent != null && !parent.isDirectory && !parent.mkdirs()) refuse(ModuleRefusedException.Reason.UNSAFE_PATH)
                    try {
                        z.getInputStream(entry).use { input -> target.outputStream().use { AddOnPackage.copyCapped(input, it, left) } }
                    } catch (e: IOException) {
                        if (target.length() + COPY_SLACK >= left) refuse(ModuleRefusedException.Reason.TOO_BIG)
                        throw e
                    }
                    left -= target.length()
                }
            }
        } catch (_: ZipException) {
            refuse(ModuleRefusedException.Reason.NOT_A_ZIP)
        }
        return readInfo(dest)
    }

    /** Reads an unpacked module's `module.prop`. */
    fun readInfo(dir: File): ScriptModuleInfo {
        val prop = File(dir, MODULE_PROP)
        if (!prop.isFile) refuse(ModuleRefusedException.Reason.NO_MODULE_PROP)
        if (prop.length() > MAX_PROP_BYTES) refuse(ModuleRefusedException.Reason.BAD_PROP)
        val props = parseProps(prop.readText())
        val id = props["id"]?.takeIf { ID.matches(it) } ?: refuse(ModuleRefusedException.Reason.BAD_PROP)
        val action = props["action"]?.takeIf { it.isNotEmpty() } ?: "action.sh"
        val web = props["webui"]?.takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: WEB_FOLDERS
        return ScriptModuleInfo(
            id = id,
            name = props["name"].orEmpty().ifEmpty { id }.take(80),
            version = props["version"].orEmpty().take(40),
            versionCode = props["versionCode"]?.toLongOrNull() ?: 0,
            author = props["author"].orEmpty().take(80),
            description = props["description"].orEmpty().take(1000),
            action = safePath(action)?.takeIf { File(dir, it).isFile },
            hasService = File(dir, SERVICE).isFile,
            hasWebUi = web.any { folder -> safePath(folder)?.let { File(dir, "$it/index.html").isFile } == true },
        )
    }

    fun parseProps(text: String): Map<String, String> =
        text
            .removePrefix("\uFEFF")
            .lineSequence()
            .map { it.trim() }
            .filter { !it.startsWith("#") && '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

    /** [name] if it stays inside the module folder on every shell and file system, else null. */
    fun safePath(name: String): String? =
        name.takeIf {
            it.isNotEmpty() &&
                it.none { c -> c == '\\' || c.isISOControl() } &&
                it.split('/').none { part -> part.isEmpty() || part == "." || part == ".." }
        }

    /** Every file under [dir] by its relative path, in a fixed order. */
    fun files(dir: File): Map<String, File> =
        dir
            .walkTopDown()
            .filter { it.isFile }
            .associateBy { it.relativeTo(dir).invariantSeparatorsPath }
            .toSortedMap()

    /** Changes whenever any file's path or content does. */
    fun digest(dir: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        files(dir).forEach { (path, file) ->
            sha.update("$path\u0000${file.length()}\u0000".toByteArray())
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sha.update(buf, 0, n)
                }
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    /** Writes [dir] as a tar stream, the one archive every Android shell can unpack from stdin. */
    fun writeTar(
        dir: File,
        out: OutputStream,
    ) {
        files(dir).forEach { (path, file) ->
            val name = path.toByteArray()
            if (name.size > 100) {
                // GNU long name: a pseudo entry whose content is the real path.
                out.write(tarHeader("././@LongLink".toByteArray(), name.size + 1L, 'L'))
                out.write(name)
                out.write(ByteArray(padded(name.size + 1L) + 1))
            }
            val size = file.length()
            out.write(tarHeader(name.copyOf(minOf(name.size, 100)), size, '0'))
            file.inputStream().use { it.copyTo(out) }
            out.write(ByteArray(padded(size)))
        }
        out.write(ByteArray(TAR_BLOCK * 2))
    }

    private fun padded(size: Long): Int = ((TAR_BLOCK - size % TAR_BLOCK) % TAR_BLOCK).toInt()

    private fun tarHeader(
        name: ByteArray,
        size: Long,
        type: Char,
    ): ByteArray {
        val h = ByteArray(TAR_BLOCK)

        fun put(
            at: Int,
            text: String,
        ) = text.toByteArray().copyInto(h, at)
        name.copyInto(h)
        put(100, "0000700")
        put(108, "0000000")
        put(116, "0000000")
        put(124, "%011o".format(size))
        put(136, "00000000000")
        put(148, "        ")
        h[156] = type.code.toByte()
        put(257, "ustar  ")
        put(148, "%06o".format(h.sumOf { it.toInt() and 0xff }) + "\u0000 ")
        return h
    }

    /** True for files worth showing as text. */
    fun isText(file: File): Boolean =
        file.inputStream().use { input ->
            val head = ByteArray(8 * 1024)
            val n = input.read(head)
            n < 0 || (0 until n).none { head[it] == 0.toByte() }
        }

    /** Line by line changes, marked "+ " and "- ", with [context] unchanged lines around each. */
    fun diff(
        old: String,
        new: String,
        context: Int = 2,
    ): String {
        val a = old.lines()
        val b = new.lines()
        val start = a.zip(b).takeWhile { (x, y) -> x == y }.size
        val end =
            minOf(
                a
                    .asReversed()
                    .zip(b.asReversed())
                    .takeWhile { (x, y) -> x == y }
                    .size,
                minOf(a.size, b.size) - start,
            )
        val x = a.subList(start, a.size - end)
        val y = b.subList(start, b.size - end)
        val lines = ArrayList<String>()
        a.subList(0, start).mapTo(lines) { "  $it" }
        if (x.size.toLong() * y.size > MAX_DIFF_CELLS) {
            x.mapTo(lines) { "- $it" }
            y.mapTo(lines) { "+ $it" }
        } else {
            val common = Array(x.size + 1) { IntArray(y.size + 1) }
            for (i in x.indices.reversed()) {
                for (j in y.indices.reversed()) {
                    common[i][j] = if (x[i] == y[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
                }
            }
            var i = 0
            var j = 0
            while (i < x.size || j < y.size) {
                when {
                    i < x.size && j < y.size && x[i] == y[j] -> {
                        lines += "  ${x[i]}"
                        i++
                        j++
                    }
                    j == y.size || (i < x.size && common[i + 1][j] >= common[i][j + 1]) -> lines += "- ${x[i++]}"
                    else -> lines += "+ ${y[j++]}"
                }
            }
        }
        a.subList(a.size - end, a.size).mapTo(lines) { "  $it" }

        val keep = BooleanArray(lines.size)
        lines.forEachIndexed { n, line ->
            if (!line.startsWith("  ")) for (k in maxOf(0, n - context)..minOf(lines.lastIndex, n + context)) keep[k] = true
        }
        return buildString {
            lines.forEachIndexed { n, line ->
                if (keep[n]) {
                    append(line).append('\n')
                } else if (n == 0 || keep[n - 1]) {
                    append("…\n")
                }
            }
        }.trimEnd('\n')
    }

    private const val MAX_DIFF_CELLS = 4_000_000L
    private const val COPY_SLACK = 16 * 1024

    private fun refuse(reason: ModuleRefusedException.Reason): Nothing = throw ModuleRefusedException(reason)
}
