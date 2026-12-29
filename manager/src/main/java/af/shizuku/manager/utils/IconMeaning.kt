package af.shizuku.manager.utils

import android.content.Context
import androidx.preference.PreferenceGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.Hct
import java.util.concurrent.ConcurrentHashMap

/**
 * What a settings row or Home card is about, for the experimental "Icon colors by meaning". Rows
 * take their section's meaning, so only pages, sections and Home cards are listed here.
 *
 * [hue] is an HCT hue; null is a neutral grey. Neighbouring hues are at least 40 degrees apart, and
 * none is a pure red, which stays reserved for errors.
 */
enum class IconMeaning(
    val hue: Double?,
) {
    STATUS(165.0),
    LOOK(345.0),
    RUNNING(255.0),
    ACCESS(85.0),
    ADD_ONS(300.0),
    TOOLS(45.0),
    INFO(null),
    ;

    /**
     * (container, glyph) colours, light or dark to match the theme. Not harmonized with the accent:
     * that would pull neighbouring meanings together, and LOOK towards red under a red accent.
     */
    fun colors(context: Context): Pair<Int, Int> {
        val seed = Hct.from(hue ?: 0.0, if (hue == null) 0.0 else CHROMA, 40.0).toInt()
        val roles = MaterialColors.getColorRoles(context, seed)
        return roles.accentContainer to roles.onAccentContainer
    }

    companion object {
        private const val CHROMA = 36.0

        private val KNOWN =
            mapOf(
                // Settings
                "status_at_a_glance" to STATUS,
                "nav_personalization" to LOOK,
                "nav_behavior" to RUNNING,
                "nav_root_integration" to ACCESS,
                "nav_modules_plugins" to ADD_ONS,
                "nav_experimental" to TOOLS,
                "nav_advanced" to TOOLS,
                "nav_about" to INFO,
                // Personalization
                "category_color_theme" to LOOK,
                "category_app_identity" to LOOK,
                "category_shape_style" to LOOK,
                "category_motion_display" to LOOK,
                "category_layout_nav" to LOOK,
                "category_floating_nav" to LOOK,
                "category_app_interactions" to LOOK,
                "category_home_screen" to LOOK,
                "category_language" to INFO,
                // Startup & behavior
                "category_startup" to RUNNING,
                "category_adb_connection" to RUNNING,
                "category_network_activity" to STATUS,
                "category_verified_install" to ACCESS,
                "category_behavior_notifications" to STATUS,
                "category_behavior_compat" to TOOLS,
                // Root & compatibility
                "category_stock_shizuku_compat" to RUNNING,
                "category_su_bridge" to ACCESS,
                "category_root_modules" to ACCESS,
                "category_ghost_bridge" to TOOLS,
                "category_unlocked_bootloader" to TOOLS,
                "category_security" to ACCESS,
                // Advanced & diagnostics
                "category_core" to ACCESS,
                "category_system" to ACCESS,
                "category_diagnostics" to STATUS,
                "category_adb_tools" to TOOLS,
                "category_backup" to TOOLS,
                "diagnostics_dashboard" to STATUS,
                // Developer options
                "nav_developer_options" to TOOLS,
                "category_debug" to TOOLS,
                "category_motion" to LOOK,
                "category_command_line" to TOOLS,
                "category_unrestricted_access" to ACCESS,
                // Experimental
                "category_experimental_featured" to LOOK,
                "category_experimental_features" to LOOK,
                "category_experimental_color" to LOOK,
                "category_experimental_in_development" to TOOLS,
                "category_experimental" to TOOLS,
                // Modules
                "category_module_ai_core" to ADD_ONS,
                "category_module_apk_scan" to ADD_ONS,
                "category_module_dhizuku" to ADD_ONS,
                "category_dhizuku_admin" to ACCESS,
                // About
                "category_about_app" to INFO,
                "category_about_updates" to STATUS,
                "category_about_project" to INFO,
                // Home cards
                "home_plugins" to ADD_ONS,
                "home_permission_manager" to ACCESS,
                "home_manage_apps" to ACCESS,
                "home_learn_more" to INFO,
                "home_terminal" to TOOLS,
                "home_device_control" to TOOLS,
                "home_app_backup" to TOOLS,
                "home_automation" to RUNNING,
                "home_start_root" to RUNNING,
                "home_start_adb" to RUNNING,
                "home_start_wireless_adb" to RUNNING,
                "home_start_adaptive" to RUNNING,
                "home_shizuku_companion" to RUNNING,
            )

        private val inherited = ConcurrentHashMap<String, IconMeaning>()

        fun of(key: String?): IconMeaning = key?.let { KNOWN[it] ?: inherited[it] } ?: INFO

        /**
         * Gives rows their section's meaning. Call before their icons or switches are coloured. The
         * first section a row is seen in wins, so a row moved by the layout editor keeps its colour.
         */
        fun learn(
            group: PreferenceGroup,
            parent: IconMeaning? = null,
        ) {
            val own = group.key?.let { KNOWN[it] } ?: parent
            for (i in 0 until group.preferenceCount) {
                val child = group.getPreference(i)
                val key = child.key
                if (own != null && key != null && key !in KNOWN) inherited.putIfAbsent(key, own)
                if (child is PreferenceGroup) learn(child, own)
            }
        }
    }
}
