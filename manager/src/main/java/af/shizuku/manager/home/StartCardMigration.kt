package af.shizuku.manager.home

/**
 * Pure rules that map the old three start cards (root 3, wireless 4, computer 5) onto the one
 * adaptive card (16), so saved card orders, hidden cards and backups from any version keep working.
 * The old ids stay in the saved order; they are only skipped when the adaptive card is shown.
 */
object StartCardMigration {
    const val ID_START = 16L
    private val OLD = listOf(3L, 4L, 5L)

    /** The saved order plus anything missing: the adaptive card takes the place of the first old start card. */
    fun mergeOrder(
        saved: List<Long>?,
        defaults: List<Long>,
    ): List<Long> {
        if (saved.isNullOrEmpty()) return defaults
        val merged = saved.toMutableList()
        if (ID_START !in merged) {
            val at = merged.indexOfFirst { it in OLD }
            if (at >= 0) merged.add(at, ID_START)
        }
        defaults.forEach { if (it !in merged) merged.add(it) }
        return merged
    }

    /** Whether [id] counts as hidden. The adaptive card is hidden when it, or all three old cards, were. */
    fun isHidden(
        id: Long,
        hidden: Set<String>,
    ): Boolean =
        if (id == ID_START) {
            ID_START.toString() in hidden || OLD.all { it.toString() in hidden }
        } else {
            id.toString() in hidden
        }

    /** The hidden set after toggling [id]; toggling the adaptive card clears or sets all its aliases. */
    fun toggled(
        id: Long,
        hidden: Set<String>,
    ): Set<String> {
        val next = hidden.toMutableSet()
        if (id == ID_START) {
            if (isHidden(id, hidden)) {
                next.remove(ID_START.toString())
                OLD.forEach { next.remove(it.toString()) }
            } else {
                next.add(ID_START.toString())
            }
        } else if (!next.remove(id.toString())) {
            next.add(id.toString())
        }
        return next
    }

    /** Whether a card in the order is drawn, given whether the one adaptive start card is on. */
    fun isRendered(
        id: Long,
        combined: Boolean,
    ): Boolean =
        when (id) {
            ID_START -> combined
            in OLD -> !combined
            else -> true
        }
}
