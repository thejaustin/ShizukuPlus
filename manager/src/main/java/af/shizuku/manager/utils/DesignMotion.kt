package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuSettings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.material3.MotionScheme
import androidx.dynamicanimation.animation.SpringForce

/**
 * The design themes' springs, and the "Feel" that tunes them.
 *
 * - Standard and Expressive are the M3 tokens Compose and MDC ship.
 * - Expressive Plus is ours: livelier spatial springs that still settle quickly, for the fluid
 *   controls that build on M3 Expressive.
 * - One UI matches the timings measured in One UI's own Settings (no bounce): a critically damped
 *   spring settles to 2% in about 5.83 / sqrt(stiffness) seconds, so 300 ms is ~375, 450 ms ~166.
 *
 * The View side gets the same numbers from ThemeOverlay.Motion.* in themes_overlay.xml
 * (DesignMotionTest keeps the two in step); [adjust] applies the Feel on top for MotionUtils.
 */
object DesignMotion {
    const val STANDARD = "standard"
    const val EXPRESSIVE = "expressive"
    const val EXPRESSIVE_PLUS = "expressive_plus"
    const val ONE_UI = "oneui"

    const val FEEL_DEFAULT = "default"
    const val FEEL_SOFTER = "softer"
    const val FEEL_SNAPPIER = "snappier"
    const val FEEL_BOUNCY = "bouncy"

    data class Spring(
        val stiffness: Float,
        val damping: Float,
    )

    data class Springs(
        val fastSpatial: Spring,
        val defaultSpatial: Spring,
        val slowSpatial: Spring,
        val fastEffects: Spring,
        val defaultEffects: Spring,
        val slowEffects: Spring,
    )

    private val M3_EFFECTS = Triple(Spring(3800f, 1f), Spring(1600f, 1f), Spring(800f, 1f))

    val THEMES: Map<String, Springs> =
        mapOf(
            STANDARD to
                Springs(
                    Spring(1400f, 0.9f),
                    Spring(700f, 0.9f),
                    Spring(300f, 0.9f),
                    M3_EFFECTS.first,
                    M3_EFFECTS.second,
                    M3_EFFECTS.third,
                ),
            EXPRESSIVE to
                Springs(
                    Spring(800f, 0.6f),
                    Spring(380f, 0.8f),
                    Spring(200f, 0.8f),
                    M3_EFFECTS.first,
                    M3_EFFECTS.second,
                    M3_EFFECTS.third,
                ),
            EXPRESSIVE_PLUS to
                Springs(
                    Spring(1000f, 0.62f),
                    Spring(450f, 0.74f),
                    Spring(240f, 0.78f),
                    Spring(4200f, 1f),
                    Spring(1800f, 1f),
                    Spring(900f, 1f),
                ),
            // Switch thumb 300 ms, sub-page 450 ms, slow sheets ~550 ms; press 100 ms, page fade
            // 150 ms, slow fades 300 ms.
            ONE_UI to
                Springs(
                    Spring(375f, 1f),
                    Spring(166f, 1f),
                    Spring(111f, 1f),
                    Spring(3360f, 1f),
                    Spring(1500f, 1f),
                    Spring(375f, 1f),
                ),
        )

    /** The design theme in use; Standard while animations are off, since nothing moves anyway. */
    fun theme(): String = ShizukuSettings.getDesignTheme()

    fun feel(): String = ShizukuSettings.getMotionFeel()

    fun springs(
        theme: String = theme(),
        feel: String = feel(),
    ): Springs {
        val base = THEMES[theme] ?: THEMES.getValue(EXPRESSIVE)
        if (feel == FEEL_DEFAULT) return base
        return Springs(
            tune(base.fastSpatial, feel, spatial = true),
            tune(base.defaultSpatial, feel, spatial = true),
            tune(base.slowSpatial, feel, spatial = true),
            tune(base.fastEffects, feel, spatial = false),
            tune(base.defaultEffects, feel, spatial = false),
            tune(base.slowEffects, feel, spatial = false),
        )
    }

    /**
     * Softer is 25% longer (stiffness x0.64), Snappier 30% shorter (x2.04). Bouncy lowers the
     * spatial damping to 0.55 and leaves effects alone: alpha and colour must never overshoot.
     */
    fun tune(
        s: Spring,
        feel: String,
        spatial: Boolean,
    ): Spring =
        when (feel) {
            FEEL_SOFTER -> Spring(s.stiffness * 0.64f, s.damping)
            FEEL_SNAPPIER -> Spring(s.stiffness * 2.04f, s.damping)
            FEEL_BOUNCY -> if (spatial) Spring(s.stiffness * 0.8f, minOf(s.damping, 0.55f)) else s
            else -> s
        }

    /** Applies the Feel to a spring MotionUtils resolved from the theme (which already holds the design theme). */
    fun adjust(
        force: SpringForce,
        spatial: Boolean,
    ): SpringForce {
        val feel = feel()
        if (feel == FEEL_DEFAULT) return force
        val tuned = tune(Spring(force.stiffness, force.dampingRatio), feel, spatial)
        return force.setStiffness(tuned.stiffness).setDampingRatio(tuned.damping)
    }

    /**
     * The one-handed header's snap after a release. Always critically damped: the header's offset is
     * clamped at both ends, so an overshoot would stall there and rebound as a hitch. Settle times
     * (5.83 / sqrt(k)): Standard ~220 ms, Expressive ~300 ms, Expressive Plus ~275 ms, One UI ~250 ms
     * (its slow-release snap). The Feel scales the stiffness only.
     */
    fun headerSnap(
        theme: String,
        feel: String = feel(),
    ): Spring {
        val stiffness =
            when (theme) {
                STANDARD -> 700f
                EXPRESSIVE_PLUS -> 450f
                ONE_UI -> 544f
                else -> 380f
            }
        return tune(Spring(stiffness, 1f), feel, spatial = true).copy(damping = 1f)
    }

    /** The Compose scheme for [theme] and [feel]: the library's own when nothing is changed. */
    fun composeScheme(
        theme: String = theme(),
        feel: String = feel(),
    ): MotionScheme {
        if (feel == FEEL_DEFAULT) {
            if (theme == STANDARD) return MotionScheme.standard()
            if (theme == EXPRESSIVE) return MotionScheme.expressive()
        }
        return SpringScheme(springs(theme, feel))
    }

    private class SpringScheme(
        private val s: Springs,
    ) : MotionScheme {
        private fun <T> spec(x: Spring): FiniteAnimationSpec<T> = spring(dampingRatio = x.damping, stiffness = x.stiffness)

        override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spec(s.defaultSpatial)

        override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spec(s.fastSpatial)

        override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spec(s.slowSpatial)

        override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = spec(s.defaultEffects)

        override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = spec(s.fastEffects)

        override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = spec(s.slowEffects)
    }
}
