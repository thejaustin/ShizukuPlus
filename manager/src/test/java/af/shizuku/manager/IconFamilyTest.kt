package af.shizuku.manager

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldNotBe
import java.io.File

/**
 * Every 24dp icon is one family: Material Symbols Rounded (960 viewport), tinted by the theme.
 * A new ic_*_24 vector in the old Material Icons grid (24 viewport) or with a stray tint fails here.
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

        test("24dp icons use Material Symbols Rounded") {
            val dirs = drawableDirs()
            dirs.isEmpty() shouldNotBe true
            val bad = mutableListOf<String>()
            var checked = 0
            for (dir in dirs) {
                dir.listFiles { f -> f.name.startsWith("ic_") && f.name.endsWith("_24.xml") }!!.forEach { f ->
                    val name = f.name.removeSuffix(".xml")
                    val text = f.readText()
                    if (!text.contains("<vector") || name in customIcons) return@forEach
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
    })
