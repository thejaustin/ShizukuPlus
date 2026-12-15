package af.shizuku.manager.settings

import af.shizuku.core.ui.compose.controlContainer
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.HapticUtils
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.util.AttributeSet
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.SchemeExpressive
import com.google.android.material.color.utilities.SchemeFidelity
import com.google.android.material.color.utilities.SchemeFruitSalad
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeNeutral
import com.google.android.material.color.utilities.SchemeRainbow
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.SchemeVibrant
import com.google.android.material.color.utilities.TonalPalette
import com.google.android.material.color.utilities.Variant

/**
 * Accent seeds per custom_accent key. Copy of SEEDS / DEFAULT_SEED in
 * scripts/dev/palette/GenerateAccents.java - keep the two in step.
 */
internal object PaletteSeeds {
    private const val DEFAULT_SEED = 0xFF4355B9.toInt()

    fun forAccent(accent: String?): Int =
        when (accent) {
            "VIOLET" -> 0xFF7B1FA2.toInt()
            "GREEN" -> 0xFF00796B.toInt()
            "CRIMSON" -> 0xFFC2185B.toInt()
            "OCEAN" -> 0xFF0288D1.toInt()
            "AMBER" -> 0xFF8B4000.toInt()
            "ROSE" -> 0xFF9D2C3D.toInt()
            "SLATE" -> 0xFF3B4CB8.toInt()
            "CYAN" -> 0xFF00838F.toInt()
            "NEON" -> 0xFF7C4DFF.toInt()
            else -> DEFAULT_SEED
        }
}

/**
 * Palette style picker: one tile per style (SharedPreferences key palette_style, String), each
 * previewing primary / secondary / tertiary of that style for the chosen accent and the current
 * light or dark mode. Disabled (greyed) while system colours are on; the fragment owns that and
 * the recreate, this class only draws and stores.
 */
class PaletteStylePickerPreference
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : Preference(context, attrs),
        SharedPreferences.OnSharedPreferenceChangeListener {
        private val selected = mutableStateOf(ShizukuSettings.getPaletteStyle())
        private val accent = mutableStateOf(currentAccent())

        init {
            layoutResource = R.layout.preference_compose
            isSelectable = false
        }

        private fun currentAccent(): String? = ShizukuSettings.getPreferences()?.getString("custom_accent", "DEFAULT")

        private fun labelFor(key: String): String = context.getString(PaletteStyles.labelRes(key))

        override fun getSummary(): CharSequence? =
            if (isEnabled) {
                labelFor(selected.value)
            } else {
                context.getString(R.string.settings_palette_style_summary_disabled)
            }

        override fun onAttached() {
            super.onAttached()
            ShizukuSettings.getPreferences()?.registerOnSharedPreferenceChangeListener(this)
            selected.value = ShizukuSettings.getPaletteStyle()
            accent.value = currentAccent()
        }

        override fun onDetached() {
            super.onDetached()
            ShizukuSettings.getPreferences()?.unregisterOnSharedPreferenceChangeListener(this)
        }

        override fun onSharedPreferenceChanged(
            prefs: SharedPreferences?,
            key: String?,
        ) {
            when (key) {
                ShizukuSettings.Keys.KEY_PALETTE_STYLE -> selected.value = ShizukuSettings.getPaletteStyle()
                "custom_accent" -> accent.value = currentAccent()
            }
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val cv = holder.findViewById(R.id.preference_compose_view) as? ComposeView ?: holder.itemView as? ComposeView ?: return
            val enabled = isEnabled
            val prefIcon = icon
            val prefTitle = title
            val prefSummary = summary
            cv.setPreferenceContent {
                ComposePreferenceRow(title = prefTitle, summary = prefSummary, enabled = enabled, icon = prefIcon) {
                    PaletteTiles(enabled, selected.value, accent.value) { value ->
                        if (value != selected.value && callChangeListener(value)) {
                            selected.value = value
                            persistString(value)
                            notifyChanged() // summary shows the label
                        }
                    }
                }
            }
        }
    }

internal object PaletteStyles {
    val keys = listOf("shizuku", "tonal_spot", "vibrant", "expressive", "neutral", "monochrome", "fidelity", "content", "rainbow", "fruit_salad", "classic")

    fun labelRes(key: String): Int =
        when (key) {
            "tonal_spot" -> R.string.settings_palette_style_tonal_spot
            "vibrant" -> R.string.settings_palette_style_vibrant
            "expressive" -> R.string.settings_palette_style_expressive
            "neutral" -> R.string.settings_palette_style_neutral
            "monochrome" -> R.string.settings_palette_style_monochrome
            "fidelity" -> R.string.settings_palette_style_fidelity
            "content" -> R.string.settings_palette_style_content
            "rainbow" -> R.string.settings_palette_style_rainbow
            "fruit_salad" -> R.string.settings_palette_style_fruit_salad
            "classic" -> R.string.settings_palette_style_classic
            else -> R.string.settings_palette_style_shizuku
        }

    /** The scheme a style builds for [seed]; contrast 0 (standard), as the tile only previews hues. */
    private fun scheme(
        key: String,
        seed: Int,
        dark: Boolean,
    ): DynamicScheme {
        val hct = Hct.fromInt(seed)
        return when (key) {
            "tonal_spot" -> SchemeTonalSpot(hct, dark, 0.0)
            "vibrant" -> SchemeVibrant(hct, dark, 0.0)
            "expressive" -> SchemeExpressive(hct, dark, 0.0)
            "neutral" -> SchemeNeutral(hct, dark, 0.0)
            "monochrome" -> SchemeMonochrome(hct, dark, 0.0)
            "fidelity" -> SchemeFidelity(hct, dark, 0.0)
            "content", "shizuku" -> SchemeContent(hct, dark, 0.0) // Shizuku = Content on the icon seed
            "rainbow" -> SchemeRainbow(hct, dark, 0.0)
            "fruit_salad" -> SchemeFruitSalad(hct, dark, 0.0)
            else -> {
                // Classic: the CorePalette recipe from GenerateAccents.java's ACCENT
                // variant (primary chroma 48..64, muted secondary, tertiary hue +60).
                val hue = hct.hue
                val chroma = hct.chroma.coerceIn(48.0, 64.0)
                DynamicScheme(
                    hct,
                    Variant.TONAL_SPOT,
                    dark,
                    0.0,
                    TonalPalette.fromHueAndChroma(hue, chroma),
                    TonalPalette.fromHueAndChroma(hue, 16.0),
                    TonalPalette.fromHueAndChroma((hue + 60) % 360, 24.0),
                    TonalPalette.fromHueAndChroma(hue, 4.0),
                    TonalPalette.fromHueAndChroma(hue, 8.0),
                )
            }
        }
    }

    /** Primary, secondary, tertiary of a style for the accent seed. */
    fun swatches(
        key: String,
        seed: Int,
        dark: Boolean,
    ): List<Color> {
        val colors = MaterialDynamicColors()
        val s = scheme(key, seed, dark)
        return listOf(colors.primary(), colors.secondary(), colors.tertiary()).map { Color(it.getArgb(s)) }
    }
}

@Composable
private fun PaletteTiles(
    enabled: Boolean,
    selectedKey: String,
    accent: String?,
    onSelect: (String) -> Unit,
) {
    val view = LocalView.current
    val dark = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val seed = PaletteSeeds.forAccent(accent)
    val swatches = remember(seed, dark) { PaletteStyles.keys.associateWith { PaletteStyles.swatches(it, seed, dark) } }
    val disabledAlpha = if (enabled) 1f else 0.38f

    Column {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp)
                    .selectableGroup(),
        ) {
            PaletteStyles.keys.forEach { key ->
                val isSelected = key == selectedKey
                val label = stringResource(PaletteStyles.labelRes(key))
                val description = if (isSelected) stringResource(R.string.settings_palette_style_selected_cd, label) else label
                val corner by animateDpAsState(
                    if (isSelected) 20.dp else 14.dp,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "paletteCorner",
                )
                val fill by animateColorAsState(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.controlContainer,
                    label = "paletteFill",
                )
                val shape = RoundedCornerShape(corner)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier =
                        Modifier
                            .widthIn(min = 84.dp)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(fill)
                            // Ring only on the selected tile; unselected tiles stay borderless.
                            .border(2.dp, if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                            .semantics { contentDescription = description }
                            .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) {
                                HapticUtils.segmentTick(view)
                                onSelect(key)
                            }.padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                        swatches[key].orEmpty().forEach { color ->
                            // Hairline outline keeps a dark swatch visible on AMOLED black.
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(color.copy(alpha = disabledAlpha))
                                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f * disabledAlpha), CircleShape),
                            )
                        }
                    }
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        color =
                            (if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                .copy(alpha = disabledAlpha),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.settings_palette_style_helper),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = disabledAlpha),
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
