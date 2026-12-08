package af.shizuku.manager.settings

/** Layouts that ship with the app. They only change defaults, so a user's own edits still win. */
object SettingsLayoutPresets {
    private val allSections =
        listOf(
            "category_color_theme",
            "category_app_identity",
            "category_shape_style",
            "category_motion_display",
            "category_layout_nav",
            "category_floating_nav",
            "category_app_interactions",
            "category_home_screen",
            "category_language",
            "category_core",
            "category_system",
            "category_diagnostics",
            "category_adb_tools",
            "category_backup",
            "category_experimental_features",
            "category_experimental_color",
            "category_experimental_in_development",
            "category_startup",
            "category_adb_connection",
            "category_network_activity",
            "category_verified_install",
            "category_behavior_notifications",
            "category_behavior_compat",
            "category_stock_shizuku_compat",
            "category_su_bridge",
            "category_root_modules",
            "category_ghost_bridge",
            "category_unlocked_bootloader",
            "category_security",
            "category_dhizuku_admin",
            "category_debug",
            "category_command_line",
            "category_unrestricted_access",
        )

    private val tuning =
        listOf(
            "category_app_identity",
            "category_shape_style",
            "category_motion_display",
            "category_layout_nav",
            "category_floating_nav",
            "category_app_interactions",
            "category_adb_tools",
            "category_verified_install",
            "category_behavior_compat",
            "category_experimental_in_development",
        )

    val all: List<LayoutProfile> =
        listOf(
            LayoutProfile(
                id = "preset:compact",
                name = "Compact",
                layout = SettingsLayout(collapsed = allSections.associateWith { true }),
                builtin = true,
            ),
            LayoutProfile(
                id = "preset:essentials",
                name = "Essentials",
                layout = SettingsLayout(collapsed = tuning.associateWith { true }),
                builtin = true,
            ),
            LayoutProfile(
                id = "preset:open",
                name = "Everything open",
                layout = SettingsLayout(collapsed = allSections.associateWith { false }),
                builtin = true,
            ),
        )

    fun byId(id: String): LayoutProfile? = all.firstOrNull { it.id == id }
}
