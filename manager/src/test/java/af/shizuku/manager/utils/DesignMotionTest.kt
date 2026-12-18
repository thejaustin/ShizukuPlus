package af.shizuku.manager.utils

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * Views read the design themes' springs from ThemeOverlay.Motion.* in themes_overlay.xml and
 * Compose from DesignMotion.THEMES; the two must hold the same numbers.
 */
class DesignMotionTest :
    FunSpec({
        val xml =
            listOf("src/main/res/values/themes_overlay.xml", "manager/src/main/res/values/themes_overlay.xml")
                .map(::File)
                .first { it.exists() }
                .readText()

        fun item(
            style: String,
            name: String,
        ): Float {
            val body =
                Regex("""<style name="${Regex.escape(style)}"[^>]*>(.*?)</style>""", RegexOption.DOT_MATCHES_ALL)
                    .find(xml)
                    ?.groupValues
                    ?.get(1) ?: error("missing $style")
            return Regex("""<item name="$name">([^<]+)</item>""")
                .find(body)!!
                .groupValues[1]
                .trim()
                .toFloat()
        }

        mapOf("ExpressivePlus" to DesignMotion.EXPRESSIVE_PLUS, "OneUi" to DesignMotion.ONE_UI).forEach { (overlay, theme) ->
            test("$overlay overlay matches DesignMotion.THEMES") {
                val s = DesignMotion.THEMES.getValue(theme)
                mapOf(
                    "FastSpatial" to s.fastSpatial,
                    "DefaultSpatial" to s.defaultSpatial,
                    "SlowSpatial" to s.slowSpatial,
                    "FastEffects" to s.fastEffects,
                    "DefaultEffects" to s.defaultEffects,
                    "SlowEffects" to s.slowEffects,
                ).forEach { (slot, spring) ->
                    val style = "Motion.ShizukuPlus.Spring.$overlay.$slot"
                    xml.contains("<item name=\"motionSpring$slot\">@style/$style</item>") shouldBe true
                    item(style, "stiffness") shouldBe (spring.stiffness plusOrMinus 0.01f)
                    item(style, "damping") shouldBe (spring.damping plusOrMinus 0.001f)
                }
            }
        }

        test("Feel never makes effects bounce") {
            DesignMotion.THEMES.values.forEach { base ->
                val bouncy = DesignMotion.springs(DesignMotion.EXPRESSIVE, DesignMotion.FEEL_BOUNCY)
                bouncy.fastEffects.damping shouldBe 1f
                DesignMotion.tune(base.defaultEffects, DesignMotion.FEEL_BOUNCY, spatial = false) shouldBe base.defaultEffects
            }
        }
    })
