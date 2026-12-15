package rikka.shizuku.server.util

/**
 * Decides whether a tar archive is safe to extract into a directory. App data commonly holds
 * symlinks (the `lib` link into /data/app, links apps make themselves), so those are allowed;
 * what isn't is an entry written through one, which is how a crafted archive escapes the
 * target. Hard links, device nodes and fifos, absolute names and `..` are refused outright.
 */
object ArchiveVetting {

    enum class Type { FILE, DIRECTORY, SYMLINK, HARD_LINK, OTHER }

    class Entry(val name: String, val type: Type)

    /** @param entries every entry of the archive, in archive order (see [TarReader]). */
    fun isSafe(entries: List<Entry>): Boolean {
        val normalized = entries.map { normalize(it.name) ?: return false }
        val links = HashSet<String>()
        entries.forEachIndexed { i, entry ->
            when (entry.type) {
                Type.FILE, Type.DIRECTORY -> Unit
                Type.SYMLINK -> if (normalized[i].isEmpty()) return false else links += normalized[i]
                Type.HARD_LINK, Type.OTHER -> return false
            }
        }
        if (links.isEmpty()) return true
        // Whatever the order in the archive: nothing may sit below a link, or replace one.
        return normalized.withIndex().none { (i, name) ->
            (name in links && entries[i].type != Type.SYMLINK) || ancestors(name).any { it in links }
        }
    }

    /**
     * The same decision from a tar listing, for a caller that has no access to the archive
     * itself. Prefer [isSafe] on [TarReader] entries: a listing is text, and an entry name
     * holding a line break can make it describe entries that are not there.
     *
     * @param names entry names from `tar -tf`.
     * @param verbose the matching `tar -tvf` lines, in the same order; the first character is
     *     the entry type, and links print "->" (toybox) or "link to" (GNU) after the name.
     */
    fun isSafe(names: List<String>, verbose: List<String>): Boolean {
        if (names.size != verbose.size) return false
        return isSafe(
            names.mapIndexed { i, name ->
                val line = verbose[i]
                val type = when (line.firstOrNull()) {
                    'd' -> Type.DIRECTORY
                    // A regular-file mode with a link target is a hard link.
                    '-' -> if (" -> " in line || " link to " in line) Type.HARD_LINK else Type.FILE
                    'l' -> Type.SYMLINK
                    else -> Type.OTHER
                }
                Entry(name, type)
            },
        )
    }

    /** "a/b/c" -> "a", "a/b". */
    private fun ancestors(name: String): Sequence<String> = sequence {
        var slash = name.indexOf('/')
        while (slash >= 0) {
            yield(name.substring(0, slash))
            slash = name.indexOf('/', slash + 1)
        }
    }

    /** "./a//b/" -> "a/b"; null when absolute or climbing out with "..". */
    private fun normalize(name: String): String? {
        if (name.startsWith("/")) return null
        val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }
}
