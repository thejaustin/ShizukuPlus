package af.shizuku.manager.widget

import kotlin.math.max
import kotlin.math.min

/**
 * Pure maths behind the navigation bar's stretchy indicator and label fitting, kept free of
 * Android types so it can be unit tested on the JVM.
 *
 * All x values are screen-space (left to right), so a right-to-left layout needs no special case:
 * the direction of travel is read from where the pill goes, never from the tab index.
 */
object NavIndicatorMath {
    /** Window shared by the page slide and the pill stretch. */
    const val TRANSITION_MS = 300

    /** The lagging edge starts this far into the move (same as Obtainium+'s Interval(0.22, 1.0)). */
    const val LAG_START = 0.22f

    data class Edges(
        val left: Float,
        val right: Float,
    )

    fun easeOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    /** Progress of the leading edge at overall time [t] (0..1). */
    fun leadProgress(t: Float): Float = easeOutCubic(t)

    /** Progress of the trailing edge at overall time [t]: waits [LAG_START], then eases out. */
    fun lagProgress(t: Float): Float = easeOutCubic(((t - LAG_START) / (1f - LAG_START)).coerceIn(0f, 1f))

    private fun lerp(
        a: Float,
        b: Float,
        f: Float,
    ) = a + (b - a) * f

    /**
     * The pill's edges at time [t] while it moves from [from] to [to]. The edge on the side it
     * travels towards leads; the other follows, so the pill stretches and then snaps shut. A move
     * that does not change position (a retarget onto the same slot) just resolves directly.
     */
    fun edgesAt(
        from: Edges,
        to: Edges,
        t: Float,
    ): Edges {
        val movingRight = (to.left + to.right) >= (from.left + from.right)
        val lead = leadProgress(t)
        val lag = lagProgress(t)
        return if (movingRight) {
            Edges(left = lerp(from.left, to.left, lag), right = lerp(from.right, to.right, lead))
        } else {
            Edges(left = lerp(from.left, to.left, lead), right = lerp(from.right, to.right, lag))
        }
    }

    /**
     * Text size, in the same unit as the inputs, that makes a label of [naturalWidth] at [baseSize]
     * fit [available]: never above [baseSize], never below [minSize]. Below the floor the label
     * ellipsizes instead of shrinking further.
     */
    fun fitTextSize(
        baseSize: Float,
        naturalWidth: Float,
        available: Float,
        minSize: Float,
    ): Float {
        if (naturalWidth <= 0f || available <= 0f || naturalWidth <= available) return baseSize
        return max(minSize, min(baseSize, baseSize * available / naturalWidth))
    }
}
