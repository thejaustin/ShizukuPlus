package af.shizuku.manager

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldNotBe
import java.io.File

/**
 * The experimental icon set (ic_*_24_ms) is one family: Material Symbols Rounded (960 viewport),
 * tinted by the theme, and each one stands in for a classic ic_*_24 of the same name. The classic
 * icons stay the default, so they are not checked for the grid; notification icons of either set
 * must never carry a tint.
 */
class IconFamilyTest :
    FunSpec({
        // Custom or brand artwork with no Symbols equivalent. Add to this list only on purpose.
        val customIcons =
            setOf(
                "ic_wadb_24",
                "ic_server_ok_24",
                "ic_server_error_24",
                "ic_numeric_1_circle_outline_24",
                "ic_numeric_2_circle_outline_24",
                "ic_numeric_3_circle_outline_24",
                "ic_root_24",
                "ic_notification_server_ok_24",
            )
        // Notification icons must carry no tint (see NotificationIconTintRegressionTest).
        val untintedPrefix = "ic_notification_"
        val allowedTints = setOf("?attr/colorControlNormal", "?attr/colorPrimary")

        fun drawableDirs(): List<File> {
            val roots = listOf(File("src/main"), File("manager/src/main"), File("../core/ui/src/main"), File("core/ui/src/main"))
            return roots.map { File(it, "res/drawable") }.filter { it.isDirectory }
        }

        fun attr(
            text: String,
            name: String,
        ): String? = Regex("""android:$name\s*=\s*"([^"]*)"""").find(text)?.groupValues?.get(1)

        test("experimental 24dp icons use Material Symbols Rounded") {
            val dirs = drawableDirs()
            dirs.isEmpty() shouldNotBe true
            val bad = mutableListOf<String>()
            var checked = 0
            for (dir in dirs) {
                dir.listFiles { f -> f.name.startsWith("ic_") && f.name.endsWith("_24_ms.xml") }!!.forEach { f ->
                    val name = f.name.removeSuffix(".xml")
                    val text = f.readText()
                    if (!File(dir, name.removeSuffix("_ms") + ".xml").isFile) bad += "$name: no classic icon of the same name"
                    if (!text.contains("<vector") || name.removeSuffix("_ms") in customIcons) return@forEach
                    checked++
                    if (attr(text, "viewportWidth") != "960") bad += "$name: viewportWidth is not 960 (old Material Icons grid)"
                    val tint = attr(text, "tint")
                    if (name.startsWith(untintedPrefix)) {
                        if (tint != null) bad += "$name: notification icon must not declare a tint"
                    } else if (tint !in allowedTints) {
                        bad += "$name: tint is $tint, expected ?attr/colorControlNormal or ?attr/colorPrimary"
                    }
                }
            }
            (checked > 0) shouldNotBe false
            bad.shouldBeEmpty()
        }

        // A 24-unit drawing labelled 960 draws as a speck in the corner, so the icon looks missing.
        test("icon drawings fill the grid they declare") {
            val command = Regex("""[MLHVCSQT]([^A-Za-z]*)""")
            val number = Regex("""-?\d*\.?\d+""")
            var checked = 0
            val bad =
                drawableDirs().flatMap { dir ->
                    dir.listFiles { f -> f.name.startsWith("ic_") && f.name.endsWith(".xml") }!!.mapNotNull { f ->
                        val text = f.readText()
                        val grid = attr(text, "viewportWidth")?.toDoubleOrNull() ?: return@mapNotNull null
                        val scale = attr(text, "scaleX")?.toDoubleOrNull() ?: 1.0
                        val farthest =
                            Regex("""pathData="([^"]*)"""")
                                .findAll(text)
                                .flatMap { command.findAll(it.groupValues[1]) }
                                .flatMap { number.findAll(it.groupValues[1]) }
                                .maxOfOrNull { it.value.toDouble() } ?: return@mapNotNull null
                        checked++
                        if (farthest * scale < grid * 0.2) "${f.name}: reaches ${farthest * scale} of $grid" else null
                    }
                }
            (checked > 0) shouldNotBe false
            bad.shouldBeEmpty()
        }

        test("notification icons carry no tint in either set") {
            val bad =
                drawableDirs().flatMap { dir ->
                    dir
                        .listFiles { f -> f.name.startsWith(untintedPrefix) && f.name.endsWith(".xml") }!!
                        .filter { attr(it.readText(), "tint") != null }
                        .map { it.name }
                }
            bad.shouldBeEmpty()
        }
    })
