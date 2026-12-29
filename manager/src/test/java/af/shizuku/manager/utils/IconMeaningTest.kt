package af.shizuku.manager.utils

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ktx.themeColor
import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.view.ContextThemeWrapper
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IconMeaningTest {
    /** Like a vector: a LayerDrawable that is mutated gets a copy of it, not this object. */
    private class CloningGlyph : ColorDrawable(Color.WHITE) {
        var tint: ColorStateList? = null

        override fun setTintList(tintList: ColorStateList?) {
            tint = tintList
        }

        override fun getConstantState() =
            object : ConstantState() {
                override fun newDrawable() = CloningGlyph().also { it.tint = tint }

                override fun getChangingConfigurations() = 0
            }
    }

    private lateinit var context: ContextThemeWrapper

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        ShizukuSettings.initialize(app)
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .commit()
        context = ContextThemeWrapper(app, R.style.AppTheme)
    }

    private fun checkColors() {
        val pairs = IconMeaning.entries.map { it to it.colors(context) }
        for ((meaning, colors) in pairs) {
            println("$meaning #%06x on #%06x".format(colors.second and 0xFFFFFF, colors.first and 0xFFFFFF))
            assertTrue("$meaning contrast", ColorUtils.calculateContrast(colors.second, colors.first) >= 4.5)
        }
        assertEquals("every meaning has its own container", pairs.size, pairs.map { it.second.first }.toSet().size)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun lightColorsAreReadableAndDistinct() = checkColors()

    @Test
    @Config(qualifiers = "night")
    fun darkColorsAreReadableAndDistinct() = checkColors()

    @Test
    fun everySettingsSectionHasAMeaning() {
        val source = File("src/main/java/af/shizuku/manager/utils/IconMeaning.kt").readText()
        val keys =
            File("src/main/res/xml")
                .listFiles { f -> f.name.startsWith("settings_") }!!
                .flatMap { Regex("android:key=\"((?:category|nav)_[a-z_]+)\"").findAll(it.readText()).map { m -> m.groupValues[1] } }
        assertTrue(keys.size > 30)
        assertEquals(emptyList<String>(), keys.filter { "\"$it\" to" !in source })
    }

    @Test
    fun rowsTakeTheirSectionsMeaningAndKeepItWhenMoved() {
        fun section(
            key: String,
            row: String,
        ) = PreferenceManager(context).createPreferenceScreen(context).also { screen ->
            val category = PreferenceCategory(context).apply { this.key = key }
            screen.addPreference(category)
            category.addPreference(Preference(context).apply { this.key = row })
        }
        IconMeaning.learn(section("category_startup", "test_row"))
        assertEquals(IconMeaning.RUNNING, IconMeaning.of("test_row"))
        IconMeaning.learn(section("category_backup", "test_row"))
        assertEquals(IconMeaning.RUNNING, IconMeaning.of("test_row"))
        assertEquals(IconMeaning.INFO, IconMeaning.of(null))
    }

    @Test
    fun switchOverridesThePickedModeWithoutChangingIt() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString(ShizukuSettings.Keys.KEY_ICON_COLOR_MODE, "per_icon")
            .commit()
        assertEquals(IconStyleHelper.ColorMode.PER_ICON, IconStyleHelper.currentColorMode())
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_ICON_COLOR_MEANING, true)
            .commit()
        assertEquals(IconStyleHelper.ColorMode.MEANING, IconStyleHelper.currentColorMode())
        assertEquals("per_icon", ShizukuSettings.getIconColorMode())
    }

    @Test
    fun homeCardGlyphKeepsItsColorAcrossRebinds() {
        // The card layouts give the ImageView a tint of its own, as CardIcon.Droplet does.
        val glyph = CloningGlyph()
        val view = ImageView(context).apply { imageTintList = ColorStateList.valueOf(Color.RED) }
        view.setImageDrawable(glyph)
        for (style in IconStyleHelper.Style.entries) {
            repeat(2) {
                IconStyleHelper.applyToCardIcon(view, glyph, "home_terminal", style, IconStyleHelper.ColorMode.MEANING)
                val expected =
                    when (style) {
                        IconStyleHelper.Style.STANDARD -> context.themeColor(R.attr.colorPrimary)
                        IconStyleHelper.Style.OUTLINED -> context.themeColor(R.attr.colorOnSurfaceVariant)
                        IconStyleHelper.Style.TWO_TONE -> IconMeaning.TOOLS.colors(context).second
                    }
                var shown = view.drawable
                if (style == IconStyleHelper.Style.TWO_TONE) shown = (shown as LayerDrawable).getDrawable(1)
                if (shown is InsetDrawable) shown = shown.drawable
                assertEquals("$style", expected, (shown as CloningGlyph).tint?.defaultColor)
            }
        }
    }
}
