package af.shizuku.manager.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SettingsLayoutCodecTest {
    private val icons = setOf("sparkle", "bolt")

    private fun ok(raw: String) = SettingsLayoutCodec.decode(raw, icons) as LayoutDecode.Ok

    private val sample =
        SettingsLayout(
            titles = mapOf("theme" to "Look"),
            summaries = mapOf("theme" to "My look"),
            iconNames = mapOf("theme" to "bolt"),
            moves = mapOf("theme" to "advanced#cat_x", "other" to "cat_y"),
            order = mapOf("cat_y" to listOf("a", "shortcut:b")),
            sections = mapOf("behavior" to mapOf("abc" to "Mine")),
            sectionTitles = mapOf("cat_y" to "Renamed"),
            collapsed = mapOf("cat_y" to true),
        )

    @Test
    fun newerSchemaIsReadBestEffort() {
        val r = ok("""{"schemaVersion":99,"titles":{"ok":"Fine"},"futureField":{"x":1}}""")
        assertTrue(r.newerSchema)
        assertEquals(mapOf("ok" to "Fine"), r.layout.titles)
        assertFalse(ok(SettingsLayoutCodec.encode(sample)).newerSchema)
    }

    @Test
    fun movesIntoUndefinedCustomSectionAreDropped() {
        val r = ok("""{"schemaVersion":1,"moves":{"a":"custom:nope","b":"custom:real"},"sections":{"behavior":{"real":"Mine"}}}""")
        assertEquals(mapOf("b" to "custom:real"), r.layout.moves)
        assertEquals(1, r.dropped)
    }

    @Test
    fun customSectionMovesSurviveEncodeDecode() {
        val layout =
            SettingsLayout(
                moves = mapOf("a" to "custom:s1", "b" to "behavior#custom:s1", "c" to "other#custom:s1"),
                sections = mapOf("behavior" to mapOf("s1" to "Mine")),
            )
        val r = ok(SettingsLayoutCodec.encode(layout))
        assertEquals(mapOf("a" to "custom:s1", "b" to "behavior#custom:s1"), r.layout.moves)
    }

    @Test
    fun roundTrips() {
        val r = ok(SettingsLayoutCodec.encode(sample))
        assertEquals(sample, r.layout)
        assertEquals(0, r.dropped)
    }

    @Test
    fun emptyEncodesToEmpty() {
        assertTrue(ok(SettingsLayoutCodec.encode(SettingsLayout.EMPTY)).layout.isEmpty)
    }

    @Test
    fun rejectsGarbageMissingAndNewerVersion() {
        assertTrue(SettingsLayoutCodec.decode("nope", icons) is LayoutDecode.Rejected)
        assertTrue(SettingsLayoutCodec.decode("{\"titles\":{}}", icons) is LayoutDecode.Rejected)
    }

    @Test
    fun rejectsOversizedInput() {
        val big = "{\"schemaVersion\":1,\"pad\":\"" + "x".repeat(SettingsLayoutRules.MAX_IMPORT_BYTES) + "\"}"
        assertTrue(SettingsLayoutCodec.decode(big, icons) is LayoutDecode.Rejected)
    }

    @Test
    fun dropsLockedUnknownAndMalformedEntries() {
        val r =
            ok(
                """{"schemaVersion":1,
                "titles":{"nav_about":"Hacked","ok":"Fine","bad key!":"x","blank":"  "},
                "icons":{"ok":"sparkle","ok2":"not_an_icon"},
                "moves":{"m1":"nopage#g","m2":"advanced#g","m3":"g"},
                "sections":{"nopage":{"a":"x"},"behavior":{"a":"Ok"}},
                "futureField":123}""",
            )
        assertEquals(mapOf("ok" to "Fine"), r.layout.titles)
        assertEquals(mapOf("ok" to "sparkle"), r.layout.iconNames)
        assertEquals(mapOf("m2" to "advanced#g", "m3" to "g"), r.layout.moves)
        assertEquals(mapOf("behavior" to mapOf("a" to "Ok")), r.layout.sections)
        assertTrue(r.dropped >= 6)
    }

    @Test
    fun capsLengthsAndCounts() {
        val long = "x".repeat(SettingsLayoutRules.MAX_TITLE + 1)
        assertTrue(ok("""{"schemaVersion":1,"titles":{"a":"$long"}}""").layout.titles.isEmpty())
        val many = (0 until SettingsLayoutRules.MAX_ENTRIES + 50).joinToString(",") { "\"k$it\":\"t\"" }
        assertEquals(SettingsLayoutRules.MAX_ENTRIES, ok("""{"schemaVersion":1,"titles":{$many}}""").layout.titles.size)
    }

    @Test
    fun layerUserWinsPerKeyAndOrderIsReplaced() {
        val base = SettingsLayout(titles = mapOf("a" to "1", "b" to "2"), order = mapOf("g" to listOf("x", "y")))
        val top = SettingsLayout(titles = mapOf("a" to "9"), order = mapOf("g" to listOf("y")))
        val r = SettingsLayoutCodec.layer(base, top)
        assertEquals(mapOf("a" to "9", "b" to "2"), r.titles)
        assertEquals(listOf("y"), r.order["g"])
    }

    @Test
    fun unsavedChangesDetection() {
        assertFalse(SettingsLayoutCodec.hasUnsavedChanges(SettingsLayout.EMPTY, null))
        assertTrue(SettingsLayoutCodec.hasUnsavedChanges(sample, null))
        val p = LayoutProfile("1", "n", sample)
        assertFalse(SettingsLayoutCodec.hasUnsavedChanges(sample, p))
        assertTrue(SettingsLayoutCodec.hasUnsavedChanges(sample.copy(titles = emptyMap()), p))
    }

    @Test
    fun pageIdsAreStableAndRoundTrip() {
        assertEquals(
            setOf(
                "personalization",
                "behavior",
                "advanced",
                "developer",
                "experimental",
                "modules",
                "module_ai_core",
                "module_apk_scan",
                "module_dhizuku",
                "root",
                "about",
            ),
            SettingsPages.ids,
        )
        SettingsPages.ids.forEach { assertEquals(it, SettingsPages.idOf(SettingsPages.classOf(it)!!)) }
    }

    @Test
    fun hostileFileKeepsOnlyValidParts() {
        val raw =
            """{"schemaVersion":1,"titles":{"ok":"Fine","../x":"bad","nav_about":"locked","n":5},
            "moves":{"a":"nowhere#grp","b":"advanced#grp","c":"x y"},
            "icons":{"a":"not_an_icon","b":"bolt"},"collapsed":{"cat":"yes","cat2":true},"extra":{"deep":[1,2]}}"""
        val r = ok(raw)
        assertEquals(mapOf("ok" to "Fine"), r.layout.titles)
        assertEquals(mapOf("b" to "advanced#grp"), r.layout.moves)
        assertEquals(mapOf("b" to "bolt"), r.layout.iconNames)
        assertEquals(mapOf("cat2" to true), r.layout.collapsed)
        assertTrue(r.dropped >= 7)
    }
}
