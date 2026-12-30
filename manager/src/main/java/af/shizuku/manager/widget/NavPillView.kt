package af.shizuku.manager.widget

import af.shizuku.manager.ShizukuSettings
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * The navigation bar's indicator pill. It sits behind the tabs and stretches between them: the edge
 * on the side it travels towards moves first and the other follows (see [NavIndicatorMath]).
 * A new target mid-flight starts from wherever the edges are now.
 */
class NavPillView(
    context: Context,
) : View(context) {
    private val shape = MaterialShapeDrawable()
    private var left = 0f
    private var right = 0f
    private var top = 0f
    private var bottom = 0f
    private var hasPosition = false
    private var animator: ValueAnimator? = null
    private var targetLeft = 0f
    private var targetRight = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
    }

    fun setStyle(
        color: Int,
        appearance: ShapeAppearanceModel,
    ) {
        shape.shapeAppearanceModel = appearance
        shape.fillColor =
            android.content.res.ColorStateList
                .valueOf(color)
        invalidate()
    }

    /**
     * Moves the pill to [l]..[r] (nav coordinates). Without [animate], or with animations off in
     * the app, it jumps. [startAt] (0 to 1) joins a glide already under way on another copy of
     * the bar.
     */
    fun moveTo(
        l: Float,
        r: Float,
        t: Float,
        b: Float,
        animate: Boolean,
        startAt: Float = 0f,
    ) {
        val off = ShizukuSettings.getAnimationDurationScale() <= 0f
        if (hasPosition && animator?.isRunning == true && l == targetLeft && r == targetRight) return
        top = t
        bottom = b
        if (!hasPosition || !animate || off) {
            animator?.cancel()
            left = l
            right = r
            targetLeft = l
            targetRight = r
            hasPosition = true
            invalidate()
            return
        }
        if (animator?.isRunning != true && l == left && r == right) return
        animator?.cancel()
        val from = NavIndicatorMath.Edges(left, right)
        val to = NavIndicatorMath.Edges(l, r)
        targetLeft = l
        targetRight = r
        animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                // ValueAnimator already follows the system animator scale.
                duration = NavIndicatorMath.TRANSITION_MS.toLong()
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    val e = NavIndicatorMath.edgesAt(from, to, it.animatedFraction)
                    left = e.left
                    right = e.right
                    invalidate()
                }
                if (startAt > 0f) setCurrentFraction(startAt.coerceAtMost(1f))
                start()
            }
    }

    /** How far the glide on screen has come, 1 when the pill is at rest. */
    val glideProgress: Float
        get() = animator?.takeIf { it.isRunning }?.animatedFraction ?: 1f

    // Takes no space of its own: the bar's frame wraps its content and measures a MATCH_PARENT
    // child with AT_MOST first, so the default measure (the whole window) stretched the bar to
    // full height. The frame's second pass gives the real size EXACTLY.
    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize(0, heightMeasureSpec))
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!hasPosition || right <= left) return
        shape.setBounds(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
        shape.draw(canvas)
    }
}
