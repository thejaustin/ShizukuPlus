package af.shizuku.manager.utils

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * The experimental switch designs that apply to any MaterialSwitch, so Settings rows and the app
 * list look the same. "Icon is the switch" needs an icon container and stays with settings rows.
 */
object SwitchDesign {
    const val STANDARD = "standard"
    const val ICON_SWITCH = "icon_switch"
    const val SHAPE_THUMB = "shape_thumb"

    private object NoDrawable

    /** Gives [switch] the shape thumb when that design is on, or puts its own thumb back. */
    fun applyThumb(
        switch: MaterialSwitch,
        onKey: String? = null,
        offKey: String? = null,
        colorKey: String? = null,
    ) {
        applyIconColors(switch, colorKey)
        if (ShizukuSettings.getSwitchRowDesign() == SHAPE_THUMB) {
            if (switch.getTag(R.id.tag_switch_default_thumb) == null) {
                switch.setTag(R.id.tag_switch_default_thumb, switch.thumbDrawable ?: NoDrawable)
            }
            // Rebound list rows call this on every bind: keep the thumb while nothing it's drawn from changed.
            val key = thumbKey(switch, onKey, offKey)
            if (switch.getTag(R.id.tag_switch_shape_thumb_key) != key || switch.thumbDrawable !is MorphShapeDrawable) {
                switch.thumbDrawable = shapeThumb(switch, onKey, offKey)
                switch.setTag(R.id.tag_switch_shape_thumb_key, key)
            }
        } else {
            switch.setTag(R.id.tag_switch_shape_thumb_key, null)
            val defaultThumb = switch.getTag(R.id.tag_switch_default_thumb)
            if (defaultThumb != null && defaultThumb !== NoDrawable) {
                switch.thumbDrawable = defaultThumb as? Drawable
            }
        }
        // Standard M3E switch: check / close icon in the thumb.
        switch.setThumbIconResource(R.drawable.m3_switch_thumb_icon)
    }

    /**
     * Experimental: while on, the track takes the colour of the row icon's container and the thumb
     * its glyph colour, so the switch matches the icon (and its spinning shape) beside it. Off
     * and with the option off, the switch's own tints come back.
     */
    private fun applyIconColors(
        switch: MaterialSwitch,
        colorKey: String?,
    ) {
        if (switch.getTag(R.id.tag_switch_default_track_tint) == null) {
            switch.setTag(R.id.tag_switch_default_track_tint, switch.trackTintList ?: NoDrawable)
            switch.setTag(R.id.tag_switch_default_thumb_tint, switch.thumbTintList ?: NoDrawable)
            switch.setTag(R.id.tag_switch_default_thumb_icon_tint, switch.thumbIconTintList ?: NoDrawable)
        }
        if (ShizukuSettings.isSwitchMatchIconColorEnabled()) {
            val mode =
                IconStyleHelper.currentColorMode().let {
                    // The app list has no key: without a meaning, an on switch would look grey (off).
                    if (it == IconStyleHelper.ColorMode.MEANING && colorKey == null) IconStyleHelper.ColorMode.UNIFORM else it
                }
            val (container, glyph) = IconStyleHelper.twoToneColors(switch.context, mode, colorKey)
            val defaultTrack = switch.getTag(R.id.tag_switch_default_track_tint) as? ColorStateList
            val defaultThumb = switch.getTag(R.id.tag_switch_default_thumb_tint) as? ColorStateList
            switch.trackTintList = defaultTrack?.let { mergeChecked(it, container) }
            switch.thumbTintList = defaultThumb?.let { mergeChecked(it, glyph) }
            // The tick sits on the glyph-coloured thumb, so it takes the container colour.
            val defaultIcon = switch.getTag(R.id.tag_switch_default_thumb_icon_tint) as? ColorStateList
            switch.thumbIconTintList = defaultIcon?.let { mergeChecked(it, container) }
        } else {
            (switch.getTag(R.id.tag_switch_default_track_tint) as? ColorStateList)?.let { switch.trackTintList = it }
            (switch.getTag(R.id.tag_switch_default_thumb_tint) as? ColorStateList)?.let { switch.thumbTintList = it }
            (switch.getTag(R.id.tag_switch_default_thumb_icon_tint) as? ColorStateList)?.let { switch.thumbIconTintList = it }
        }
    }

    /** [base] with its checked-and-enabled colour swapped for [color]; other states are unchanged. */
    private fun mergeChecked(
        base: ColorStateList,
        color: Int,
    ): ColorStateList {
        val enabledChecked = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked)
        val checked = intArrayOf(android.R.attr.state_checked)
        val fallback = intArrayOf()
        val offColor = base.getColorForState(intArrayOf(android.R.attr.state_enabled), base.defaultColor)
        val disabled = base.getColorForState(intArrayOf(-android.R.attr.state_enabled), base.defaultColor)
        return ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), enabledChecked, checked, fallback),
            intArrayOf(disabled, color, color, offColor),
        )
    }

    private fun thumbKey(
        switch: MaterialSwitch,
        onKey: String?,
        offKey: String?,
    ) = listOf(
        onKey ?: ShizukuSettings.getIconMorphShape(),
        offKey ?: ShizukuSettings.getIconMorphOffShape(),
        ShizukuSettings.getIconMorphMode(),
        MaterialColors.getColor(switch, com.google.android.material.R.attr.colorOnPrimary),
    ).joinToString("|")

    /**
     * A thumb drawn in the icon shapes: the off shape while off, morphing into the on shape as it
     * slides (MaterialSwitch tints it and passes the checked state), and full size while off like
     * the M3 thumb with an icon. The check / close icon still sits on top.
     */
    private fun shapeThumb(
        switch: MaterialSwitch,
        onKey: String?,
        offKey: String?,
    ): Drawable {
        val density = switch.resources.displayMetrics.density
        val picked = ShizukuSettings.getIconMorphShape().takeIf { it != ExpressiveShapes.OFF }
        return MorphShapeDrawable(
            MaterialColors.getColor(switch, com.google.android.material.R.attr.colorOnPrimary),
            onKey ?: picked ?: ExpressiveShapes.rectKey(0.5f),
            offKey ?: ShizukuSettings.getIconMorphOffShape(),
        ).apply {
            mode = MorphMode.of(ShizukuSettings.getIconMorphMode())
            intrinsicSizePx = (24 * density).toInt()
            // The check / X icon always sits on it, and MaterialSwitch keeps a thumb with an icon
            // at the full 24dp when off too (state_with_icon); the off shape carries the state.
            shrinkWhenOff = false
            followsCheckedState = true
            growWhenPressed = true
        }
    }
}
