package af.shizuku.manager.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class SettingsLayoutPresetsTest {
    private val xmlKeys: Set<String> by lazy {
        val dir = File("src/main/res/xml")
        val found =
            dir
                .listFiles { f -> f.name.startsWith("settings_") && f.name.endsWith(".xml") }
                .orEmpty()
                .flatMap { f -> Regex("android:key=\"([^\"]+)\"").findAll(f.readText()).map { it.groupValues[1] }.toList() }
                .toSet()
        // Guards against the regex or path silently matching nothing.
        assertTrue(found.size > 100, "expected many keys, found ${found.size}")
        found
    }

    @Test
    fun presetKeysExistInTheScreens() {
        SettingsLayoutPresets.all.forEach { p ->
            val keys = p.layout.titles.keys + p.layout.iconNames.keys + p.layout.moves.keys + p.layout.collapsed.keys + p.layout.sectionTitles.keys
            keys.forEach { assertTrue(it in xmlKeys, "${p.id}: unknown key $it") }
        }
    }

    @Test
    fun presetsSurviveTheCodecUnchanged() {
        SettingsLayoutPresets.all.forEach { p ->
            val r = SettingsLayoutCodec.decode(SettingsLayoutCodec.encode(p.layout), setOf()) as LayoutDecode.Ok
            assertEquals(p.layout, r.layout, p.id)
            assertEquals(0, r.dropped, p.id)
        }
    }

    @Test
    fun presetIdsAreUniqueAndBuiltIn() {
        assertEquals(
            SettingsLayoutPresets.all.size,
            SettingsLayoutPresets.all
                .map { it.id }
                .toSet()
                .size,
        )
        assertTrue(SettingsLayoutPresets.all.all { it.builtin && it.id.startsWith("preset:") })
    }

    @Test
    fun userTextEditsWinButPresetCollapsedWins() {
        val preset = SettingsLayoutPresets.byId("preset:compact")!!.layout
        val mine = SettingsLayout(collapsed = mapOf("category_startup" to false), titles = mapOf("night_mode" to "Dark"))
        val r = SettingsLayoutCodec.layer(preset, mine)
        // Collapsed defaults come from the preset being applied, so it wins over what was there before.
        assertEquals(preset.collapsed["category_startup"], r.collapsed["category_startup"])
        assertEquals(true, r.collapsed["category_core"])
        assertEquals("Dark", r.titles["night_mode"])
    }
}
