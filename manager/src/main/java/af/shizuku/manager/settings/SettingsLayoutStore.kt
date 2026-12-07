package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-user edits to the settings layout, stored as a delta over the XML screens: only what the
 * user changed is saved, keyed by preference key. Settings added by a later update still show in
 * their default place, and keys that no longer exist are ignored.
 */
object SettingsLayoutStore {
    const val PREF_KEY = "settings_layout_overrides"
    const val SHORTCUT_PREFIX = "shortcut:"
    const val SECTION_PREFIX = "custom:"
    const val ARG_SHOW_ALL = "layout_show_all"

    /** Rows that can never be renamed, moved or re-iconed, so the editor can't lock anyone out. */
    val lockedKeys =
        setOf(
            "settings_layout_editor",
            "nav_experimental",
            "nav_about",
            "status_at_a_glance",
            "category_experimental",
        )

    /** Curated icons, stored by name so saved layouts survive resource id changes between builds. */
    val icons: LinkedHashMap<String, Int> =
        linkedMapOf(
            "sparkle" to R.drawable.ic_sparkle_24,
            "science" to R.drawable.ic_science_24,
            "palette" to R.drawable.ic_palette_24,
            "settings" to R.drawable.ic_settings_outline_24,
            "shield" to R.drawable.ic_shield_24,
            "bolt" to R.drawable.ic_bolt_24,
            "speed" to R.drawable.ic_speed_24,
            "devices" to R.drawable.ic_devices_24,
            "phone" to R.drawable.ic_smartphone_24,
            "notifications" to R.drawable.ic_notifications_24,
            "terminal" to R.drawable.ic_terminal_24,
            "code" to R.drawable.ic_code_24,
            "bug" to R.drawable.ic_bug_report_24,
            "info" to R.drawable.ic_info_24,
            "help" to R.drawable.ic_help_outline_24,
            "favorite" to R.drawable.ic_favorite_24,
            "folder" to R.drawable.ic_folder_24,
            "label" to R.drawable.ic_label_24,
            "category" to R.drawable.ic_category_24,
            "update" to R.drawable.ic_update_24,
            "history" to R.drawable.ic_history_24,
            "animation" to R.drawable.ic_animation_24,
            "contrast" to R.drawable.ic_contrast_24,
            "dark_mode" to R.drawable.ic_outline_dark_mode_24,
            "power" to R.drawable.ic_power_settings_new_24,
            "server" to R.drawable.ic_server_24,
            "touch" to R.drawable.ic_touch_app_24,
            "translate" to R.drawable.ic_outline_translate_24,
        )

    class Layout(
        val titles: MutableMap<String, String> = linkedMapOf(),
        val iconNames: MutableMap<String, String> = linkedMapOf(),
        /**
         * Where a row was moved: a group id on the same page, or "<fragment class>#<group id>" for
         * another page (shown there as a shortcut row, with the original hidden).
         */
        val moves: MutableMap<String, String> = linkedMapOf(),
        /** Category key -> row keys in the user's order. */
        val order: MutableMap<String, List<String>> = linkedMapOf(),
        /** User-made sections: page fragment class -> (section id -> title). */
        val sections: MutableMap<String, MutableMap<String, String>> = linkedMapOf(),
    ) {
        val isEmpty get() =
            titles.isEmpty() && iconNames.isEmpty() && moves.isEmpty() && order.isEmpty() && sections.isEmpty()
    }

    fun isLocked(key: String?): Boolean = key == null || key in lockedKeys

    fun load(): Layout {
        val raw = ShizukuSettings.getPreferences().getString(PREF_KEY, null) ?: return Layout()
        return try {
            val o = JSONObject(raw)
            Layout(
                titles = strings(o.optJSONObject("titles")),
                iconNames = strings(o.optJSONObject("icons")),
                moves = strings(o.optJSONObject("moves")),
                order =
                    o.optJSONObject("order")?.let { ord ->
                        ord.keys().asSequence().associateWithTo(linkedMapOf()) { k ->
                            val a = ord.getJSONArray(k)
                            (0 until a.length()).map { a.getString(it) }
                        }
                    } ?: linkedMapOf(),
                sections =
                    o.optJSONObject("sections")?.let { sec ->
                        sec.keys().asSequence().associateWithTo(linkedMapOf()) { k -> strings(sec.getJSONObject(k)) }
                    } ?: linkedMapOf(),
            )
        } catch (_: Exception) {
            Layout()
        }
    }

    fun save(layout: Layout) {
        val edit = ShizukuSettings.getPreferences().edit()
        if (layout.isEmpty) {
            edit.remove(PREF_KEY)
        } else {
            val o = JSONObject()
            o.put("titles", JSONObject(layout.titles as Map<*, *>))
            o.put("icons", JSONObject(layout.iconNames as Map<*, *>))
            o.put("moves", JSONObject(layout.moves as Map<*, *>))
            o.put("order", JSONObject().also { ord -> layout.order.forEach { (k, v) -> ord.put(k, JSONArray(v)) } })
            o.put("sections", JSONObject().also { sec -> layout.sections.forEach { (k, v) -> sec.put(k, JSONObject(v as Map<*, *>)) } })
            edit.putString(PREF_KEY, o.toString())
        }
        edit.apply()
    }

    fun reset() = save(Layout())

    /** Forget every edit made to one row. */
    fun resetItem(key: String) {
        val l = load()
        l.titles.remove(key)
        l.iconNames.remove(key)
        l.moves.remove(key)
        l.order.replaceAll { _, keys -> keys - key - "$SHORTCUT_PREFIX$key" }
        save(l)
    }

    private fun strings(o: JSONObject?): MutableMap<String, String> =
        o?.keys()?.asSequence()?.associateWithTo(linkedMapOf()) { o.getString(it) } ?: linkedMapOf()
}
