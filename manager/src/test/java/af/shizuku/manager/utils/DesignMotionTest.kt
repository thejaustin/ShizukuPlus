package af.shizuku.manager.utils

import androidx.compose.animation.core.SpringSpec
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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

        // What Compose actually runs: the library's own schemes for Standard / Expressive (which must
        // match THEMES), ours for the rest and whenever a Feel is set.
        listOf(DesignMotion.STANDARD, DesignMotion.EXPRESSIVE, DesignMotion.EXPRESSIVE_PLUS, DesignMotion.ONE_UI).forEach { theme ->
            listOf(DesignMotion.FEEL_DEFAULT, DesignMotion.FEEL_SNAPPIER, DesignMotion.FEEL_BOUNCY).forEach { feel ->
                test("composeScheme($theme, $feel) runs the expected springs") {
                    val scheme = DesignMotion.composeScheme(theme, feel)
                    val want = DesignMotion.springs(theme, feel)
                    val spatial = scheme.defaultSpatialSpec<Float>().shouldBeInstanceOf<SpringSpec<Float>>()
                    spatial.stiffness shouldBe (want.defaultSpatial.stiffness plusOrMinus 0.5f)
                    spatial.dampingRatio shouldBe (want.defaultSpatial.damping plusOrMinus 0.001f)
                    val fast = scheme.fastSpatialSpec<Float>().shouldBeInstanceOf<SpringSpec<Float>>()
                    fast.stiffness shouldBe (want.fastSpatial.stiffness plusOrMinus 0.5f)
                    fast.dampingRatio shouldBe (want.fastSpatial.damping plusOrMinus 0.001f)
                    val effects = scheme.defaultEffectsSpec<Float>().shouldBeInstanceOf<SpringSpec<Float>>()
                    effects.stiffness shouldBe (want.defaultEffects.stiffness plusOrMinus 0.5f)
                    effects.dampingRatio shouldBe 1f
                }
            }
        }
        // The header's offset is clamped at both ends, so its snap must never overshoot.
        listOf(DesignMotion.STANDARD, DesignMotion.EXPRESSIVE, DesignMotion.EXPRESSIVE_PLUS, DesignMotion.ONE_UI).forEach { theme ->
            test("headerSnap($theme) is critically damped for every Feel") {
                listOf(DesignMotion.FEEL_DEFAULT, DesignMotion.FEEL_SOFTER, DesignMotion.FEEL_SNAPPIER, DesignMotion.FEEL_BOUNCY).forEach { feel ->
                    DesignMotion.headerSnap(theme, feel).damping shouldBe 1f
                }
            }
        }

        test("One UI header snap settles in about 250 ms") {
            val k = DesignMotion.headerSnap(DesignMotion.ONE_UI, DesignMotion.FEEL_DEFAULT).stiffness
            (5.83f / kotlin.math.sqrt(k)) shouldBe (0.25f plusOrMinus 0.01f)
        }
    })
