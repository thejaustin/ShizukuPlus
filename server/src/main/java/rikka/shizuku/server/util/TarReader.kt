package rikka.shizuku.server.util

import rikka.shizuku.server.util.ArchiveVetting.Entry
import rikka.shizuku.server.util.ArchiveVetting.Type
import java.io.InputStream

/**
 * Reads the entry headers of a tar stream so [ArchiveVetting] can judge the archive before
 * `tar` extracts it. It reads the headers themselves, not a `tar -t` listing: a listing is
 * text, and an entry name holding a line break makes it show entries that are not there.
 *
 * The reader and the extracting `tar` must agree on what the archive holds, so anything the
 * two could read differently is refused, not interpreted: a bad checksum, data after the end
 * marker, a header without the "ustar" magic or with an empty name field, pax records that
 * rename an entry or change its size, a link or directory with a data size, sizes not written
 * as plain octal. The cases were chosen by reading toybox's tar, which is what Android runs.
 */
object TarReader {
    private const val BLOCK = 512
    private const val MAX_NAME_BYTES = 4096
    private const val MAX_PAX_BYTES = 64 * 1024

    // tar pads the end of an archive with empty blocks (GNU: up to 10 KiB). Far more than that
    // is a gzip stream of nothing, there to keep the reader busy.
    private const val MAX_EMPTY_BLOCKS = 2048
    const val MAX_ENTRIES = 1_000_000

    /**
     * @param input the uncompressed tar stream; read to its end, not closed.
     * @param maxExpandedBytes cap on the summed file sizes, against an archive that unpacks to
     *     far more than it weighs.
     * @return the entries in archive order, or null when the archive is malformed, too big, or
     *     uses something this reader does not vouch for.
     */
    fun read(input: InputStream, maxExpandedBytes: Long, maxEntries: Int = MAX_ENTRIES): List<Entry>? {
        val block = ByteArray(BLOCK)
        val entries = ArrayList<Entry>()
        var longName: String? = null
        var longLink = false
        var expanded = 0L
        var ended = false
        var emptyBlocks = 0
        while (true) {
            val read = readBlock(input, block)
            if (read == 0) break
            if (read != BLOCK) return null
            if (block.all { it == 0.toByte() }) {
                ended = true
                if (++emptyBlocks > MAX_EMPTY_BLOCKS) return null
                continue
            }
            // tar stops at the end marker, or does not, depending on the implementation.
            if (ended) return null
            // toybox takes any header whose name starts with NUL for an empty block and reads
            // on, so that entry's data would be parsed as further headers.
            if (block[0] == 0.toByte()) return null
            // Without the magic, toybox reads a long-name or pax header as an ordinary file.
            if (text(block, 257, 5) != "ustar") return null
            if (!checksumMatches(block)) return null
            val size = octal(block, 124, 12, allowLeadingSpace = false) ?: return null
            when (val flag = block[156].toInt().toChar()) {
                'L' -> {
                    if (longName != null) return null
                    longName = readText(input, size, MAX_NAME_BYTES) ?: return null
                    continue
                }
                // The long name of a link's target; the target itself is not judged. toybox applies
                // it to the next entry whatever that entry's type, and a regular file with a link
                // target becomes a hard link, so it may only precede a symlink (checked below).
                'K' -> {
                    if (longLink) return null
                    readText(input, size, MAX_NAME_BYTES) ?: return null
                    longLink = true
                    continue
                }
                'x' -> {
                    val records = readText(input, size, MAX_PAX_BYTES) ?: return null
                    if (!paxIsHarmless(records)) return null
                    continue
                }
                else -> {
                    val type = when (flag) {
                        '0', '\u0000' -> Type.FILE
                        '5' -> Type.DIRECTORY
                        '2' -> Type.SYMLINK
                        '1' -> Type.HARD_LINK
                        // Includes 'g' (pax global header), sparse files, devices, fifos.
                        else -> Type.OTHER
                    }
                    if (type != Type.FILE && size != 0L) return null
                    // toybox makes any entry with a link target a link: a '0' entry with one is a
                    // hard link to that target (and its size is then ignored, so its data would
                    // be read as headers). Only a symlink or hard link may carry a target.
                    val hasLinkTarget = longLink || block[157] != 0.toByte()
                    if (hasLinkTarget && type != Type.SYMLINK && type != Type.HARD_LINK) return null
                    longLink = false
                    val name = text(block, 0, 100)
                    val prefix = text(block, 345, 155)
                    val names = when {
                        longName != null -> listOf(longName)
                        prefix.isEmpty() -> listOf(name)
                        // Not every tar honours the ustar prefix, so the entry has to be safe
                        // under both readings.
                        text(block, 257, 6) == "ustar" && block[262] == 0.toByte() -> listOf("$prefix/$name", name)
                        else -> return null
                    }
                    longName = null
                    for (n in names) {
                        if (n.isEmpty()) return null
                        entries += Entry(n, type)
                    }
                    if (entries.size > maxEntries) return null
                    expanded += size
                    if (expanded > maxExpandedBytes) return null
                    if (!skip(input, (size + BLOCK - 1) / BLOCK * BLOCK)) return null
                }
            }
        }
        // A long name or link target with no entry after it.
        return if (longName == null && !longLink) entries else null
    }

    /** Bytes read: 512, 0 at a clean end of stream, anything else for a torn block. */
    private fun readBlock(input: InputStream, block: ByteArray): Int {
        var total = 0
        while (total < block.size) {
            val n = input.read(block, total, block.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    /** The data of a header-only entry (long name, pax records), without its padding. */
    private fun readText(input: InputStream, size: Long, max: Int): String? {
        if (size <= 0 || size > max) return null
        val padded = ByteArray(((size + BLOCK - 1) / BLOCK * BLOCK).toInt())
        if (readBlock(input, padded) != padded.size) return null
        // A NUL inside would end the text here but not for tar, which walks pax records by their
        // length prefix and reads a long name in full, so the two would disagree.
        for (i in 0 until size.toInt() - 1) if (padded[i] == 0.toByte()) return null
        return text(padded, 0, size.toInt())
    }

    private fun skip(input: InputStream, bytes: Long): Boolean {
        val buffer = ByteArray(64 * 1024)
        var left = bytes
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) return false
            left -= n
        }
        return true
    }

    /** A NUL-terminated field. Latin-1 keeps every byte, so "/" and ".." are seen as tar sees them. */
    private fun text(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, Charsets.ISO_8859_1)
    }

    /**
     * An octal number field; null for base-256 (used past 8 GiB) or anything else. A size with
     * leading spaces is refused: toybox then reads past the end of the field.
     */
    private fun octal(block: ByteArray, offset: Int, length: Int, allowLeadingSpace: Boolean = true): Long? {
        val field = text(block, offset, length)
        if (!allowLeadingSpace && field.startsWith(" ")) return null
        val digits = field.trim()
        if (digits.isEmpty()) return 0
        if (digits.any { it !in '0'..'7' }) return null
        return digits.toLongOrNull(8)
    }

    private fun checksumMatches(block: ByteArray): Boolean {
        val stored = octal(block, 148, 8) ?: return false
        var sum = 0L
        for (i in block.indices) sum += if (i in 148..155) 32 else block[i].toInt() and 0xff
        return sum == stored
    }

    /**
     * pax records are "<length> <key>=<value>\n". path, linkpath and size change what the next
     * entry is, as do the GNU sparse keys; the text is searched whole, not record by record, so
     * the answer does not depend on how a tar splits the records.
     */
    private fun paxIsHarmless(records: String): Boolean =
        "path=" !in records && "size=" !in records && "GNU.sparse" !in records
}
