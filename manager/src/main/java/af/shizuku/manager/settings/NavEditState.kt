package af.shizuku.manager.settings

/** What the navigation bar sheet edits: the tabs, in order, plus the two look settings. */
data class NavConfig(
    val keys: List<String>,
    val style: String,
    val labelMode: String,
)

/** The last undoable step, so the sheet can say what happened ("Hub removed"). */
sealed interface NavChange {
    data class Removed(
        val key: String,
    ) : NavChange

    data class Added(
        val key: String,
    ) : NavChange

    data class Replaced(
        val removed: String,
        val added: String,
    ) : NavChange

    data object Preset : NavChange

    data object Reset : NavChange
}

/**
 * Pure state of the navigation bar sheet. Every function returns a new state, so the rules (2 to
 * 5 tabs, replace when full, undo) are testable without Android. The sheet writes [config] to the
 * settings after each change; undo just puts an older [NavConfig] back.
 */
data class NavEditState(
    val config: NavConfig,
    /** Tab waiting for a slot while the bar is full (the "Replace which?" state), or null. */
    val pendingReplace: String? = null,
    val undoStack: List<UndoEntry> = emptyList(),
    val lastChange: NavChange? = null,
) {
    data class UndoEntry(
        val config: NavConfig,
        val change: NavChange,
    )

    val keys: List<String> get() = config.keys
    val isFull: Boolean get() = keys.size >= MAX_TABS
    val canRemove: Boolean get() = keys.size > MIN_TABS
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    /** Removes [key] unless that would leave fewer than [MIN_TABS]. */
    fun remove(key: String): NavEditState {
        if (key !in keys || !canRemove) return this
        return commit(config.copy(keys = keys - key), NavChange.Removed(key))
    }

    /**
     * Adds [key] at the end. When the bar is full nothing is added: the sheet enters the replace
     * state instead, and [replace] finishes the swap.
     */
    fun add(key: String): NavEditState {
        if (key in keys) return this
        if (isFull) return copy(pendingReplace = key)
        return commit(config.copy(keys = keys + key), NavChange.Added(key))
    }

    /** Swaps [target] for the pending tab, in the same slot. Needs [pendingReplace]. */
    fun replace(target: String): NavEditState {
        val incoming = pendingReplace ?: return this
        if (target !in keys || incoming in keys) return copy(pendingReplace = null)
        val swapped = keys.map { if (it == target) incoming else it }
        return commit(config.copy(keys = swapped), NavChange.Replaced(removed = target, added = incoming))
    }

    fun cancelReplace(): NavEditState = if (pendingReplace == null) this else copy(pendingReplace = null)

    /** Applies a preset tab list; ignored when it breaks the 2 to 5 rule. */
    fun applyPreset(preset: List<String>): NavEditState {
        val clean = preset.distinct()
        if (clean.size !in MIN_TABS..MAX_TABS || clean == keys) return this
        return commit(config.copy(keys = clean), NavChange.Preset)
    }

    /** Back to the defaults for tabs, style and labels, as one undoable step. */
    fun reset(defaults: NavConfig): NavEditState {
        if (defaults == config) return copy(pendingReplace = null)
        return commit(defaults, NavChange.Reset)
    }

    /** Reorders without an undo step (drag and arrows write straight through). */
    fun move(
        from: Int,
        to: Int,
    ): NavEditState {
        if (from !in keys.indices || to !in keys.indices || from == to) return this
        val list = keys.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(config = config.copy(keys = list))
    }

    fun withStyle(style: String): NavEditState = copy(config = config.copy(style = style))

    fun withLabelMode(mode: String): NavEditState = copy(config = config.copy(labelMode = mode))

    /**
     * Takes back the last undoable step. Only a reset also brings back the style and label mode:
     * for any other step they keep the value the user chose since.
     */
    fun undo(): NavEditState {
        val last = undoStack.lastOrNull() ?: return this
        return copy(
            config = if (last.change == NavChange.Reset) last.config else config.copy(keys = last.config.keys),
            pendingReplace = null,
            undoStack = undoStack.dropLast(1),
            lastChange = null,
        )
    }

    private fun commit(
        next: NavConfig,
        change: NavChange,
    ): NavEditState =
        copy(
            config = next,
            pendingReplace = null,
            undoStack = (undoStack + UndoEntry(config, change)).takeLast(MAX_UNDO),
            lastChange = change,
        )

    companion object {
        const val MIN_TABS = 2
        const val MAX_TABS = 5
        const val MAX_UNDO = 10
    }
}
