package af.shizuku.manager.settings

import af.shizuku.manager.ShizukuSettings.Keys

/**
 * Rows a page hides until another setting is changed, and that setting. Search still finds these
 * rows, so a link to one goes to the setting that brings it back. Rows this phone can't have at
 * all don't belong here.
 */
object HiddenRows {
    private val shownBy =
        mapOf(
            "floating_nav_tabs" to "floating_nav_enabled",
            "floating_nav_autohide" to "floating_nav_enabled",
            "swipe_preview" to Keys.KEY_SWIPE_GESTURES_ENABLED,
            "swipe_right_row" to Keys.KEY_SWIPE_GESTURES_ENABLED,
            "swipe_left_row" to Keys.KEY_SWIPE_GESTURES_ENABLED,
            Keys.KEY_DESIGN_THEME to Keys.KEY_EXPERIMENTAL_DESIGN_THEMES,
            Keys.KEY_MOTION_FEEL to Keys.KEY_EXPERIMENTAL_DESIGN_THEMES,
            Keys.KEY_ONE_HANDED_HEADER_HEIGHT to Keys.KEY_EXPERIMENTAL_DESIGN_THEMES,
            Keys.KEY_ONE_HANDED_MOTION to Keys.KEY_EXPERIMENTAL_DESIGN_THEMES,
            // The design theme takes this switch's place.
            Keys.KEY_EXPRESSIVE_MOTION_SCHEME to Keys.KEY_DESIGN_THEME,
            "dark_style" to "night_mode",
            "custom_accent" to "use_system_color",
            "icon_color_mode" to "icon_style",
            "shape_style" to "expressive_shapes",
            "icon_morph_shape" to "expressive_shapes",
            "icon_morph_on_toggle" to "icon_morph_shape",
            "icon_morph_off_shape" to "icon_morph_on_toggle",
            "animation_intensity" to "animations_mode",
            "automation_trusted_networks" to Keys.KEY_BINDER_FIREWALL_ENABLED,
        )

    /** The setting to go to for the hidden row [key]: the first one that isn't hidden itself. Null when nothing brings it back. */
    fun shownBy(
        key: String,
        isHidden: (String) -> Boolean,
    ): String? = generateSequence(shownBy[key]) { shownBy[it] }.firstOrNull { !isHidden(it) }
}
