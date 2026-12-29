package af.shizuku.manager.utils

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ktx.themeColor
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.widget.ImageView
import androidx.preference.PreferenceGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.Hct
import kotlin.math.abs
import kotlin.math.min

object IconStyleHelper {
    enum class Style(
        val key: String,
    ) {
        STANDARD("standard"),
        OUTLINED("outlined"),
        TWO_TONE("twotone"),
        ;

        companion object {
            fun fromKey(key: String?): Style = values().firstOrNull { it.key == key } ?: TWO_TONE
        }
    }

    enum class ColorMode(
        val key: String,
    ) {
        NONE("none"),
        UNIFORM("uniform"),
        PER_ICON("per_icon"),

        /** Experimental, from its own switch and never stored as the mode. See [IconMeaning]. */
        MEANING("meaning"),
        ;

        companion object {
            fun fromKey(key: String?): ColorMode = values().firstOrNull { it.key == key } ?: UNIFORM
        }
    }

    // Evenly-spaced hue slots a per-icon color is picked from, keeping tone/chroma fixed to the
    // theme's own primary so varied hues still read as "this app's palette" rather than random.
    private const val HUE_SLOTS = 12

    fun current(): Style = Style.fromKey(ShizukuSettings.getIconStyle())

    fun currentColorMode(): ColorMode =
        if (ShizukuSettings.isIconColorMeaningEnabled()) {
            ColorMode.MEANING
        } else {
            ColorMode.fromKey(ShizukuSettings.getIconColorMode())
        }

    fun applyToTree(
        context: Context,
        group: PreferenceGroup,
        style: Style = current(),
        colorMode: ColorMode = currentColorMode(),
    ) {
        var styledCount = 0
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is PreferenceGroup) {
                applyToTree(context, pref, style, colorMode)
                // PreferenceCategory (including CollapsiblePreferenceCategory) headers
                // must never be wrapped in 48dp item icon pills
                if (pref is androidx.preference.PreferenceCategory) continue
            }
            pref.icon?.let { original ->
                pref.icon = stylize(context, original, style, colorMode, seedKey = pref.key)
                styledCount++
            }
        }
        timber.log.Timber.tag("IconStyleHelper").d(
            "applyToTree: styled %d icons in group '%s' (style=%s, mode=%s)",
            styledCount,
            group.key ?: group.title ?: "root",
            style,
            colorMode,
        )
    }

    fun stylize(
        context: Context,
        original: Drawable,
        style: Style = current(),
        colorMode: ColorMode = currentColorMode(),
        seedKey: String? = null,
        // 24dp icon in a 40dp container, the M3 list leading-icon size (matches the morph shapes).
        insetDp: Int = 8,
    ): Drawable {
        val mutable = original.mutate()
        return when (style) {
            Style.STANDARD, Style.OUTLINED -> tinted(mutable, glyphColor(context, style, colorMode, seedKey))
            Style.TWO_TONE -> {
                val (bgColor, fgColor) = twoToneColors(context, colorMode, seedKey)
                val bg = pillBackground(context, bgColor)
                val fg = tinted(mutable, fgColor)
                val density = context.resources.displayMetrics.density
                if (bg is MorphShapeDrawable) {
                    morphLayers(bg, fg, insetDp, density)
                } else {
                    LayerDrawable(arrayOf(bg, InsetDrawable(fg, (insetDp * density).toInt())))
                }
            }
        }
    }

    private fun glyphColor(
        context: Context,
        style: Style,
        colorMode: ColorMode,
        seedKey: String?,
    ): Int =
        when (style) {
            Style.STANDARD -> resolveColor(context, R.attr.colorPrimary)
            Style.OUTLINED -> resolveColor(context, R.attr.colorOnSurfaceVariant)
            Style.TWO_TONE -> twoToneColors(context, colorMode, seedKey).second
        }

    // The 12dp CardIcon/CardIcon.Droplet style used, so a plain Standard/Outlined vector still
    // renders at its native ~24dp size centered in the 48dp Home card icon slot.
    private const val CARD_ICON_PADDING_DP = 12

    // Settings rows: the M3 list leading-icon container, same as the other shapes (see stylize's
    // insetDp). Home cards keep their 48dp slot.
    private const val MORPH_CONTAINER_DP = 40
    private const val ICON_DP = 24

    /**
     * A fixed-size shape container with the icon centered on it and sized for that shape (see
     * [ExpressiveShapes.iconFraction]), so every shape holds its icon the same way. Insetting a
     * fixed 24dp icon instead let it spill over the dips of flower and star shapes.
     */
    private fun morphLayers(
        bg: MorphShapeDrawable,
        fg: Drawable,
        insetDp: Int,
        density: Float,
    ): Drawable {
        val containerDp = if (insetDp >= CARD_ICON_PADDING_DP) ICON_DP + 2 * CARD_ICON_PADDING_DP else MORPH_CONTAINER_DP
        val iconDp = containerDp * ExpressiveShapes.iconFraction(bg.shapeKey, max = ICON_DP.toFloat() / containerDp)
        val container = (containerDp * density).toInt()
        val icon = (iconDp * density).toInt()
        return LayerDrawable(arrayOf(bg, fg)).apply {
            setLayerSize(0, container, container)
            setLayerGravity(0, android.view.Gravity.CENTER)
            setLayerSize(1, icon, icon)
            setLayerGravity(1, android.view.Gravity.CENTER)
        }
    }

    /**
     * Applies the current icon style/color-mode/shape to a Home-screen card's 48dp icon slot.
     * Those cards previously always used a fixed two-tone "droplet" pill via the CardIcon.Droplet
     * XML style, ignoring the Personalization icon settings entirely. This clears that hardcoded
     * background/tint so [stylize] fully controls the result, and swaps the ImageView's own
     * padding per style: Two-Tone's pill needs to fill the whole slot (stylize's own InsetDrawable
     * provides the balanced 12dp icon-to-pill breathing room), while Standard/Outlined use the
     * same 12dp padding so the bare vector isn't stretched to fill the whole 48dp box.
     *
     * [original] must be the icon's untouched, freshly-inflated drawable - callers should capture
     * it once (e.g. in a ViewHolder's init block) rather than reading it back from the ImageView,
     * since after the first call the ImageView holds the already-styled result.
     */
    fun applyToCardIcon(
        imageView: ImageView,
        original: Drawable,
        seedKey: String,
        style: Style = current(),
        colorMode: ColorMode = currentColorMode(),
    ) {
        val context = imageView.context
        imageView.background = null
        imageView.imageTintList = null
        val padding = if (style == Style.TWO_TONE) 0 else (CARD_ICON_PADDING_DP * context.resources.displayMetrics.density).toInt()
        imageView.setPadding(padding, padding, padding, padding)
        imageView.setImageDrawable(stylize(context, original, style, colorMode, seedKey, insetDp = CARD_ICON_PADDING_DP))
        // An ImageView whose layout set a tint pushes its (now null) tint onto every new drawable,
        // which wiped the glyph colour and left the vector's own white. Put it back, on the drawable
        // the view holds: mutating a LayerDrawable clones its layers, so [original] isn't in it.
        val shown = imageView.drawable
        val glyph = if (style == Style.TWO_TONE) (shown as LayerDrawable).getDrawable(1) else shown
        tinted(glyph, glyphColor(context, style, colorMode, seedKey))
    }

    /**
     * Resolves the Two-Tone background/foreground colors for the given mode.
     * - NONE: neutral surface tones, no hue - a plain monochrome pill.
     * - UNIFORM: the theme's own primary container pair, same for every icon (previous behavior).
     * - PER_ICON: a distinct hue per icon, derived from the theme's primary HCT tone/chroma so
     *   the varied palette still reads as "this app's colors" rather than arbitrary hues, then
     *   harmonized toward primary and run through Material's color-role derivation for correct
     *   contrast in both light and dark themes. Mirrors Material Color Utilities' recommended
     *   pattern (Hct hue-rotation + MaterialColors.harmonize/getColorRoles) rather than a
     *   hand-picked fixed palette - see IconStyleHelper's audit notes.
     */
    private var cachedPrimary: Int = 0
    private val perIconColorCache = arrayOfNulls<Pair<Int, Int>>(HUE_SLOTS)

    /** (container, glyph) colours of a two-tone icon. */
    fun twoToneColors(
        context: Context,
        colorMode: ColorMode,
        seedKey: String?,
    ): Pair<Int, Int> =
        when (colorMode) {
            ColorMode.NONE ->
                resolveColor(context, R.attr.colorSurfaceVariant) to resolveColor(context, R.attr.colorOnSurfaceVariant)
            ColorMode.UNIFORM ->
                resolveColor(context, R.attr.colorPrimaryContainer) to resolveColor(context, R.attr.colorOnPrimaryContainer)
            ColorMode.MEANING -> IconMeaning.of(seedKey).colors(context)
            ColorMode.PER_ICON -> {
                val primary = resolveColor(context, R.attr.colorPrimary)
                if (primary != cachedPrimary) {
                    cachedPrimary = primary
                    java.util.Arrays.fill(perIconColorCache, null)
                }
                val slot = if (seedKey.isNullOrEmpty()) 0 else abs(seedKey.hashCode()) % HUE_SLOTS
                perIconColorCache[slot] ?: run {
                    val baseHct = Hct.fromInt(primary)
                    val hue = (baseHct.hue + slot * (360.0 / HUE_SLOTS)) % 360.0
                    val seedColor = Hct.from(hue, baseHct.chroma, baseHct.tone).toInt()
                    val harmonized = MaterialColors.harmonize(seedColor, primary)
                    val roles = MaterialColors.getColorRoles(context, harmonized)
                    val pair = roles.accentContainer to roles.onAccentContainer
                    perIconColorCache[slot] = pair
                    pair
                }
            }
        }

    /**
     * The Two-Tone pill's background shape, following the same "app personality" dial as
     * container corners (see ThemeDelegateImpl's shape_style overlays) instead of always being
     * a plain circle - "zen" keeps an asymmetric leaf/droplet look, others use progressively
     * more/less rounded rectangles. Falls back to a plain circle when expressive shapes are off.
     *
     * Public so status-driven icons (e.g. ServerStatusViewHolder, StartStockShizukuViewHolder)
     * that must keep their own semantic ok/error color logic instead of the user's color-mode
     * setting can still share the same shape, rather than reaching for the static
     * shape_droplet_background drawable directly and drifting out of sync with shape_style.
     */
    fun pillBackground(
        context: Context,
        color: Int,
    ): Drawable {
        if (!ShizukuSettings.isRoundedEdgesEnabled()) {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 0f
                setColor(color)
            }
        }
        if (!ShizukuSettings.isExpressiveShapesEnabled()) {
            return GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
        }
        val morphShape = ShizukuSettings.getIconMorphShape()
        val offShape = ShizukuSettings.getIconMorphOffShape()
        if (morphShape != ExpressiveShapes.OFF) return MorphShapeDrawable(color, morphShape, offShape)
        val density = context.resources.displayMetrics.density
        // The rounded-square styles draw through the shape engine too, so their containers can
        // morph and spin like the Expressive shapes. The corner radius stays in dp at any size.
        val roundedCorner =
            when (ShizukuSettings.getShapeStyle()) {
                "zen", "cut" -> null
                "classic" -> 2f * density
                "squircle" -> 14f * density
                else ->
                    // About 3/8 of the global rounding, so icon tiles scale with the card corners.
                    (
                        af.shizuku.manager.utils.CornerScale
                            .dp(ShizukuSettings.getCornerRoundingOverride()) * 0.375f
                    ).coerceIn(2f, 20f) * density
            }
        if (roundedCorner != null) {
            // Keyed for a 40dp container until bounds arrive; the drawable refits it to its size.
            return MorphShapeDrawable(color, ExpressiveShapes.rectKey(roundedCorner / (20f * density)), offShape, roundedCorner)
        }
        // Zen's leaf and Cut's octagon keep their own drawables; they don't morph.
        return if (ShizukuSettings.getShapeStyle() == "cut") cutDrawable(context, color) else leafDrawable(context, color)
    }

    /**
     * The Cut style's icon pill: an octagon (all four rectangle corners cut at 45°), matching the
     * shape_style overlay's CUT corner family (see themes_overlay.xml) instead of ROUNDED - keeps
     * the same "distinct silhouette per style" treatment leafDrawable() gives "zen" rather than
     * falling back to a rounded rectangle indistinguishable from the other styles.
     * GradientDrawable has no native cut-corner support (only rounded), so this draws the
     * octagon path directly via a small custom Drawable instead.
     */
    private fun cutDrawable(
        context: Context,
        color: Int,
    ): Drawable {
        val cutFraction = 0.28f // corner cut as a fraction of the shorter side
        val paint =
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
                this.color = color
            }
        return object : Drawable() {
            private val path = android.graphics.Path()

            override fun onBoundsChange(bounds: android.graphics.Rect) {
                super.onBoundsChange(bounds)
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                val cut = min(w, h) * cutFraction
                path.reset()
                path.moveTo(cut, 0f)
                path.lineTo(w - cut, 0f)
                path.lineTo(w, cut)
                path.lineTo(w, h - cut)
                path.lineTo(w - cut, h)
                path.lineTo(cut, h)
                path.lineTo(0f, h - cut)
                path.lineTo(0f, cut)
                path.close()
            }

            override fun draw(canvas: android.graphics.Canvas) {
                canvas.drawPath(path, paint)
            }

            override fun setAlpha(alpha: Int) {
                paint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
                paint.colorFilter = colorFilter
            }

            @Deprecated("Deprecated in Java", ReplaceWith("PixelFormat.TRANSLUCENT"))
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }
    }

    /**
     * An asymmetric "leaf/droplet" pill: three tight corners, one wide corner.
     * cornerRadii values are in pixels (unlike cornerRadius's dp-friendly single value used
     * elsewhere in this file's other branches), hence the explicit density multiplication here.
     */
    private fun leafDrawable(
        context: Context,
        color: Int,
    ): Drawable {
        val density = context.resources.displayMetrics.density
        val tight = 4f * density
        val wide = 20f * density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii =
                floatArrayOf(
                    tight,
                    tight, // top-left
                    wide,
                    wide, // top-right
                    tight,
                    tight, // bottom-right
                    tight,
                    tight, // bottom-left
                )
            setColor(color)
        }
    }

    /**
     * Applies a semantic status pill (server ok/error, ADB-permission-limited warning,
     * incompatible-server warning) — these always render as a Two-Tone-style pill regardless of
     * the user's icon Style setting, since muting an error/warning to Standard/Outlined would lose
     * the color signal. Still routes the shape through [pillBackground] so it follows shape_style,
     * and insets the foreground icon by [CARD_ICON_PADDING_DP] so it renders at a clean, balanced
     * 24dp centered inside the 48dp pill matching every other card.
     */
    fun applyToStatusCardIcon(
        imageView: ImageView,
        pillColor: Int,
        tintColor: Int,
    ) {
        val context = imageView.context
        val pill = pillBackground(context, pillColor)
        // Layouts using the CardIcon styles carry a backgroundTint (tertiary container) that would
        // recolour this pill and hide the colour passed in, so drop it before setting the pill.
        imageView.backgroundTintList = null
        imageView.background = pill
        imageView.imageTintList = ColorStateList.valueOf(tintColor)
        val slotDp = ICON_DP + 2 * CARD_ICON_PADDING_DP
        val iconDp =
            if (pill is MorphShapeDrawable) {
                slotDp * ExpressiveShapes.iconFraction(pill.shapeKey, max = ICON_DP.toFloat() / slotDp)
            } else {
                ICON_DP.toFloat()
            }
        val padding = ((slotDp - iconDp) / 2 * context.resources.displayMetrics.density).toInt()
        imageView.setPadding(padding, padding, padding, padding)
    }

    private fun tinted(
        drawable: Drawable,
        color: Int,
    ): Drawable {
        drawable.setTintList(ColorStateList.valueOf(color))
        return drawable
    }

    private fun resolveColor(
        context: Context,
        attr: Int,
    ): Int = context.themeColor(attr)
}
