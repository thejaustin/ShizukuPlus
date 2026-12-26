package af.shizuku.manager.settings

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure (no Android types) model of a user's settings layout, so parsing, layering and diffing run
 * in plain JVM tests. A layout is a delta over the XML screens, keyed by preference key.
 */
data class SettingsLayout(
    val titles: Map<String, String> = emptyMap(),
    val summaries: Map<String, String> = emptyMap(),
    val iconNames: Map<String, String> = emptyMap(),
    /** Row key -> "<pageId>#<groupId>", or a bare group id on the same page. */
    val moves: Map<String, String> = emptyMap(),
    /** Group id -> row keys in the user's order. */
    val order: Map<String, List<String>> = emptyMap(),
    /** User-made sections: page id -> (section id -> title). */
    val sections: Map<String, Map<String, String>> = emptyMap(),
    /** Renamed category headers: category key -> title. */
    val sectionTitles: Map<String, String> = emptyMap(),
    /** Collapsible category key -> starts collapsed. */
    val collapsed: Map<String, Boolean> = emptyMap(),
    /** Row keys hidden by the user (restorable while in layout edit mode). */
    val hidden: Set<String> = emptySet(),
) {
    val isEmpty get() = this == EMPTY

    companion object {
        val EMPTY = SettingsLayout()
    }
}

/** A saved, named snapshot of a layout. Built-in presets are read-only. */
data class LayoutProfile(
    val id: String,
    val name: String,
    val layout: SettingsLayout,
    val builtin: Boolean = false,
)

/** Fixed ids for the settings pages, so saved and shared layouts survive class renames. */
object SettingsPages {
    private val classById =
        linkedMapOf(
            "personalization" to "af.shizuku.manager.settings.PersonalizationSettingsFragment",
            "behavior" to "af.shizuku.manager.settings.BehaviorSettingsFragment",
            "advanced" to "af.shizuku.manager.settings.AdvancedSettingsFragment",
            "developer" to "af.shizuku.manager.settings.DeveloperOptionsFragment",
            "experimental" to "af.shizuku.manager.settings.ExperimentalSettingsFragment",
            "modules" to "af.shizuku.manager.settings.ModulesSettingsFragment",
            "module_ai_core" to "af.shizuku.manager.settings.AiCoreModuleFragment",
            "module_apk_scan" to "af.shizuku.manager.settings.ApkScanModuleFragment",
            "module_dhizuku" to "af.shizuku.manager.settings.DhizukuModuleFragment",
            "root" to "af.shizuku.manager.settings.RootIntegrationSettingsFragment",
            "about" to "af.shizuku.manager.settings.AboutSettingsFragment",
        )

    val ids: Set<String> get() = classById.keys

    fun idOf(fragmentClass: String): String? = classById.entries.firstOrNull { it.value == fragmentClass }?.key

    fun classOf(id: String): String? = classById[id]
}

object SettingsLayoutRules {
    const val SCHEMA_VERSION = 1
    const val MAX_IMPORT_BYTES = 64 * 1024
    const val MAX_TITLE = 60
    const val MAX_SUMMARY = 200
    const val MAX_ENTRIES = 400
    const val MAX_PROFILE_NAME = 40

    /** Rows that can never be renamed, moved or re-iconed, so the editor can't lock anyone out. */
    val lockedKeys =
        setOf(
            "settings_layout_editor",
            "nav_experimental",
            "nav_about",
            "status_at_a_glance",
            "category_experimental",
        )

    private val keyPattern = Regex("[A-Za-z0-9_.:\\-]{1,80}")
    private val groupPattern = Regex("[A-Za-z0-9_.:#\\-]{1,100}")

    fun isLocked(key: String?): Boolean = key == null || key in lockedKeys

    fun validKey(key: String) = keyPattern.matches(key)

    fun validGroup(id: String) = groupPattern.matches(id)
}

sealed interface LayoutDecode {
    /** [dropped] counts entries ignored as invalid, locked, unknown or over a limit. */
    data class Ok(
        val layout: SettingsLayout,
        val dropped: Int,
        /** Made by a newer app: known fields were read, anything this build doesn't know was ignored. */
        val newerSchema: Boolean = false,
    ) : LayoutDecode

    data class Rejected(
        val reason: RejectReason,
    ) : LayoutDecode

    enum class RejectReason { TOO_LARGE, NOT_A_LAYOUT }
}

object SettingsLayoutCodec {
    fun encode(layout: SettingsLayout): String =
        JSONObject()
            .put("schemaVersion", SettingsLayoutRules.SCHEMA_VERSION)
            .put("titles", JSONObject(layout.titles))
            .put("summaries", JSONObject(layout.summaries))
            .put("icons", JSONObject(layout.iconNames))
            .put("moves", JSONObject(layout.moves))
            .put("order", JSONObject().also { o -> layout.order.forEach { (k, v) -> o.put(k, JSONArray(v)) } })
            .put("sections", JSONObject().also { o -> layout.sections.forEach { (k, v) -> o.put(k, JSONObject(v)) } })
            .put("sectionTitles", JSONObject(layout.sectionTitles))
            .put("collapsed", JSONObject(layout.collapsed))
            .put("hidden", JSONArray(layout.hidden.sorted()))
            .toString()

    /**
     * Reads a layout from text. Everything is validated, so it is safe for files from other users:
     * a size cap, a known schema version, only known pages and icons, locked rows dropped, bounded
     * lengths and counts, unknown fields ignored.
     */
    fun decode(
        raw: String,
        allowedIcons: Set<String>,
        maxBytes: Int = SettingsLayoutRules.MAX_IMPORT_BYTES,
    ): LayoutDecode {
        if (raw.toByteArray().size > maxBytes) return LayoutDecode.Rejected(LayoutDecode.RejectReason.TOO_LARGE)
        // org.json recurses per bracket, so deep nesting can overflow the stack before any size check helps.
        var depth = 0
        var maxDepth = 0
        for (c in raw) {
            if (c == '[' || c == '{') {
                maxDepth = maxOf(maxDepth, ++depth)
            } else if (c == ']' || c == '}') {
                depth--
            }
        }
        if (maxDepth > 16) return LayoutDecode.Rejected(LayoutDecode.RejectReason.NOT_A_LAYOUT)
        val o =
            try {
                JSONObject(raw)
            } catch (_: Exception) {
                return LayoutDecode.Rejected(LayoutDecode.RejectReason.NOT_A_LAYOUT)
            }
        val version = o.optInt("schemaVersion", -1)
        if (version < 1) return LayoutDecode.Rejected(LayoutDecode.RejectReason.NOT_A_LAYOUT)
        // A newer file is still read best-effort (unknown fields are ignored) so a restore or import
        // from a newer build brings back everything this one understands. Older versions: add a
        // migration step here when the schema changes; v1 is the only shape so far.
        val newerSchema = version > SettingsLayoutRules.SCHEMA_VERSION

        var dropped = 0

        fun strings(
            name: String,
            maxLen: Int,
            keyOk: (String) -> Boolean = SettingsLayoutRules::validKey,
            valueOk: (String) -> Boolean = { true },
        ): Map<String, String> {
            val src = o.optJSONObject(name) ?: return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (k in src.keys()) {
                val v = src.opt(k) as? String
                if (out.size >= SettingsLayoutRules.MAX_ENTRIES ||
                    v == null ||
                    !keyOk(k) ||
                    SettingsLayoutRules.isLocked(k) ||
                    v.isBlank() ||
                    v.length > maxLen ||
                    !valueOk(v)
                ) {
                    dropped++
                } else {
                    out[k] = v
                }
            }
            return out
        }

        fun destinationOk(dest: String): Boolean {
            if (!SettingsLayoutRules.validGroup(dest)) return false
            if ('#' !in dest) return true
            val page = dest.substringBefore('#')
            return page in SettingsPages.ids && dest.substringAfter('#').isNotEmpty()
        }

        val order = LinkedHashMap<String, List<String>>()
        o.optJSONObject("order")?.let { src ->
            for (g in src.keys()) {
                val arr = src.optJSONArray(g)
                if (arr == null || !SettingsLayoutRules.validGroup(g) || order.size >= SettingsLayoutRules.MAX_ENTRIES) {
                    dropped++
                    continue
                }
                val keys = ArrayList<String>()
                for (i in 0 until minOf(arr.length(), SettingsLayoutRules.MAX_ENTRIES)) {
                    val k = arr.opt(i) as? String
                    if (k != null && SettingsLayoutRules.validKey(k.removePrefix(SettingsLayoutStore.SHORTCUT_PREFIX))) keys += k else dropped++
                }
                order[g] = keys
            }
        }

        val sections = LinkedHashMap<String, Map<String, String>>()
        o.optJSONObject("sections")?.let { src ->
            for (page in src.keys()) {
                val inner = src.optJSONObject(page)
                if (inner == null || page !in SettingsPages.ids) {
                    dropped++
                    continue
                }
                val m = LinkedHashMap<String, String>()
                for (id in inner.keys()) {
                    val t = inner.opt(id) as? String
                    if (t == null || t.isBlank() || t.length > SettingsLayoutRules.MAX_TITLE || !SettingsLayoutRules.validKey(id) || m.size >= 50) {
                        dropped++
                    } else {
                        m[id] = t
                    }
                }
                sections[page] = m
            }
        }

        val collapsed = LinkedHashMap<String, Boolean>()
        o.optJSONObject("collapsed")?.let { src ->
            for (k in src.keys()) {
                val v = src.opt(k) as? Boolean
                if (v == null || !SettingsLayoutRules.validKey(k) || SettingsLayoutRules.isLocked(k) || collapsed.size >= SettingsLayoutRules.MAX_ENTRIES) {
                    dropped++
                } else {
                    collapsed[k] = v
                }
            }
        }

        val hidden = LinkedHashSet<String>()
        o.optJSONArray("hidden")?.let { arr ->
            for (i in 0 until arr.length()) {
                val k = arr.opt(i) as? String
                if (k == null || !SettingsLayoutRules.validKey(k) || SettingsLayoutRules.isLocked(k) || hidden.size >= SettingsLayoutRules.MAX_ENTRIES) {
                    dropped++
                } else {
                    hidden += k
                }
            }
        }

        val layout =
            SettingsLayout(
                titles = strings("titles", SettingsLayoutRules.MAX_TITLE),
                summaries = strings("summaries", SettingsLayoutRules.MAX_SUMMARY),
                iconNames = strings("icons", 40, valueOk = { it in allowedIcons }),
                moves = strings("moves", 100, valueOk = ::destinationOk),
                order = order,
                sections = sections,
                sectionTitles = strings("sectionTitles", SettingsLayoutRules.MAX_TITLE),
                collapsed = collapsed,
                hidden = hidden,
            )
        // A move into a custom section nobody defines would make the row vanish: drop it.
        val customIds = sections.values.flatMap { it.keys }.toSet()
        val (liveMoves, deadMoves) =
            layout.moves.entries.partition { (_, dest) ->
                val g = dest.substringAfter('#')
                if (!g.startsWith(SettingsLayoutStore.SECTION_PREFIX)) {
                    true
                } else {
                    val id = g.removePrefix(SettingsLayoutStore.SECTION_PREFIX)
                    if ('#' in dest) id in sections[dest.substringBefore('#')].orEmpty() else id in customIds
                }
            }
        dropped += deadMoves.size
        return LayoutDecode.Ok(layout.copy(moves = liveMoves.associate { it.key to it.value }), dropped, newerSchema)
    }

    /** [base] with [top] on top: the user's value wins per key, and a group's order list is replaced wholesale. */
    fun layer(
        base: SettingsLayout,
        top: SettingsLayout,
    ): SettingsLayout =
        SettingsLayout(
            titles = base.titles + top.titles,
            summaries = base.summaries + top.summaries,
            iconNames = base.iconNames + top.iconNames,
            moves = base.moves + top.moves,
            order = base.order + top.order,
            sections =
                (base.sections.keys + top.sections.keys).associateWith { (base.sections[it] ?: emptyMap()) + (top.sections[it] ?: emptyMap()) },
            sectionTitles = base.sectionTitles + top.sectionTitles,
            // Collapsed defaults all come from presets (the user's own taps live in prefs), so the newly chosen preset wins.
            collapsed = top.collapsed + base.collapsed,
            hidden = base.hidden + top.hidden,
        )

    /** True when saving [working] would lose or overwrite something: it differs from what [saved] holds. */
    fun hasUnsavedChanges(
        working: SettingsLayout,
        saved: LayoutProfile?,
    ): Boolean = if (saved == null) !working.isEmpty else working != saved.layout
}
