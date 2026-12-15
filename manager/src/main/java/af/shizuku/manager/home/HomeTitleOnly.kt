package af.shizuku.manager.home

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * "Titles only" Home drag style: while edit mode is on, each movable card shrinks to its icon and
 * title so cards are short and easy to carry past each other. Views the collapse hides are
 * remembered in a tag and restored exactly, so holders that set their own visibility keep working.
 */
object HomeTitleOnly {
    private const val MIN_HEIGHT_DP = 72
    private const val EDIT_CONTROLS_MARGIN_DP = 16

    fun wanted() = ShizukuSettings.isHomeDragCompact() && HomeEditMode.isActive

    /** Brings a just-bound card in line with the current state, without animating. */
    fun sync(card: View) = set(card, wanted())

    fun restore(card: View) = set(card, false)

    /** Animates every attached movable card to the current state (call when edit mode flips). */
    fun applyAll(
        rv: RecyclerView,
        isMovable: (Int) -> Boolean,
        animate: Boolean,
    ) {
        val want = wanted()
        if (animate && ShizukuSettings.isExpressiveAnimationsEnabled()) {
            val set =
                TransitionSet()
                    .setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .addTransition(Fade())
                    .addTransition(ChangeBounds())
                    .setDuration(ShizukuSettings.scaledAnimationDuration(240))
                    .setInterpolator(PathInterpolator(0.05f, 0.7f, 0.1f, 1f))
            // The edit controls spring in on their own.
            listOf(R.id.edit_controls, R.id.drag_handle, R.id.remove_btn).forEach { set.excludeTarget(it, true) }
            TransitionManager.beginDelayedTransition(rv, set)
        }
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val pos = rv.getChildAdapterPosition(child)
            if (pos != RecyclerView.NO_POSITION && isMovable(pos)) set(child, want)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun set(
        card: View,
        compact: Boolean,
    ) {
        val content = card.findViewById<ViewGroup>(R.id.card_content) ?: return
        val hidden = card.getTag(R.id.tag_title_only) as? MutableMap<View, Int>
        val density = card.resources.displayMetrics.density
        if (compact) {
            if (hidden != null) return
            // A card's title is android:id/title or, where it heads a text pair, android:id/text1. A
            // title with neither id loses out to the summary; HomeTitleOnlyTest checks every card.
            val title =
                content.findViewById<View>(android.R.id.title)
                    ?: content.findViewById(R.id.title)
                    ?: content.findViewById(android.R.id.text1)
                    ?: return
            val keep = HashSet<View>()
            keep.add(title)
            content.findViewById<View>(android.R.id.icon)?.let { keep.add(it) }
            // Keep every ancestor of the kept views, so they stay on screen.
            for (v in keep.toList()) {
                var p = v.parent
                while (p is View && p !== content) {
                    keep.add(p)
                    p = p.parent
                }
            }
            val map = LinkedHashMap<View, Int>()
            collect(content, keep, map)
            map.keys.forEach { it.visibility = View.GONE }
            card.setTag(R.id.tag_title_only, map)
            (card as? com.google.android.material.card.MaterialCardView)?.minimumHeight = (MIN_HEIGHT_DP * density).toInt()
            (content.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.gravity = Gravity.CENTER_VERTICAL
                content.layoutParams = it
            }
            controlsParams(card)?.let {
                it.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                it.topMargin = 0
            }
        } else {
            if (hidden == null) return
            hidden.forEach { (v, vis) -> v.visibility = vis }
            card.setTag(R.id.tag_title_only, null)
            (card as? com.google.android.material.card.MaterialCardView)?.minimumHeight = 0
            (content.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.gravity = Gravity.NO_GRAVITY
                content.layoutParams = it
            }
            controlsParams(card)?.let {
                it.gravity = Gravity.TOP or Gravity.END
                it.topMargin = (EDIT_CONTROLS_MARGIN_DP * density).toInt()
            }
        }
        card.requestLayout()
    }

    private fun controlsParams(card: View) = card.findViewById<View>(R.id.edit_controls)?.layoutParams as? FrameLayout.LayoutParams

    private fun collect(
        group: ViewGroup,
        keep: Set<View>,
        out: MutableMap<View, Int>,
    ) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child in keep) {
                if (child is ViewGroup) collect(child, keep, out)
            } else if (child.visibility != View.GONE) {
                out[child] = child.visibility
            }
        }
    }
}
