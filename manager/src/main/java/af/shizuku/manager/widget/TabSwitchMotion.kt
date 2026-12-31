package af.shizuku.manager.widget

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.MotionUtils
import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * The page half of a switch between navigation bar tabs. Each tab is its own activity with its own
 * copy of the bar, so sliding the windows would carry the bar along. Instead the windows only
 * crossfade (the two bars sit in the same place and read as one), and the arriving page slides
 * inside its window, away from the side its tab sits on.
 *
 * The side always comes from the order the tabs have on the bar now, and from the tab really left,
 * so it stays right when Home is moved and when Back or a cleared task brings a page forward.
 */
internal object TabSwitchMotion {
    class Arrival(
        val from: Int,
        /** The tab that was tapped, or null after Back, when the page underneath decides. */
        val to: Int?,
        /** The bar that was tapped, whose pill is already on its way. */
        val tappedPill: WeakReference<NavPillView>?,
        val at: Long,
    )

    private const val SLIDE_FRACTION = 0.1f
    private const val SHOW_DELAY_MS = 40L
    private const val LEAVE_MS = 200L

    /** A switch older than this never arrived (the task went to the background instead). */
    private const val EXPIRES_MS = 3000L

    private var arrival: Arrival? = null
    private val openedFromBar: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap())

    /**
     * Which way the arriving page travels: 1 when its tab is further along the bar, -1 when it is
     * before the one left, 0 when either is not on the bar (then the pages only crossfade).
     */
    fun direction(
        order: List<Int>,
        from: Int,
        to: Int,
    ): Int {
        val fromIndex = order.indexOf(from)
        val toIndex = order.indexOf(to)
        return if (fromIndex < 0 || toIndex < 0) 0 else toIndex.compareTo(fromIndex)
    }

    fun begin(
        from: Int,
        to: Int,
        pill: NavPillView?,
    ) {
        arrival = Arrival(from, to, pill?.let { WeakReference(it) }, SystemClock.uptimeMillis())
    }

    /** Back on a page the bar opened leads to another tab: that page should slide in as well. */
    fun onPaused(
        activity: Activity,
        item: Int?,
    ) {
        if (item == null || !activity.isFinishing || activity !in openedFromBar || pending() != null) return
        arrival = Arrival(item, null, null, SystemClock.uptimeMillis())
    }

    private fun pending(): Arrival? = arrival?.takeIf { SystemClock.uptimeMillis() - it.at < EXPIRES_MS }

    /** The switch that led to [selected], once. */
    fun take(
        activity: Activity,
        selected: Int,
    ): Arrival? {
        val taken = pending()?.takeIf { it.to == null || it.to == selected }
        arrival = null
        if (taken?.to != null) {
            openedFromBar.add(activity)
            applyCloseFade(activity)
        }
        return taken
    }

    /** True when the bar opened this page, so closing it is a tab switch and not a step back out. */
    fun wasOpenedFromBar(activity: Activity): Boolean = activity in openedFromBar

    /** Closing fades the page off the one underneath; the bars overlap meanwhile. */
    fun applyCloseFade(activity: Activity) {
        val animated = ShizukuSettings.getAnimationDurationScale() > 0f
        val enter = if (animated) R.anim.floating_nav_hold else 0
        val exit = if (animated) R.anim.floating_nav_fade_out else 0
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, enter, exit)
        } else if (activity.isFinishing) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enter, exit)
        }
    }

    private fun pages(content: ViewGroup) = content.children.filter { it.id != R.id.floating_nav_root && it.id != R.id.floating_nav_editor }

    private fun offset(
        content: ViewGroup,
        direction: Int,
    ): Float {
        val sign = if (content.layoutDirection == View.LAYOUT_DIRECTION_RTL) -direction else direction
        val width = content.width.takeIf { it > 0 } ?: content.resources.displayMetrics.widthPixels
        return sign * SLIDE_FRACTION * width
    }

    /** Slides the page (not the bar) in from the side [direction] points to. */
    fun slideIn(
        content: ViewGroup,
        direction: Int,
    ) {
        reset(content)
        if (direction == 0 || ShizukuSettings.getAnimationDurationScale() <= 0f) return
        val start = offset(content, direction)
        pages(content).forEach { page ->
            page.translationX = start
            // The window shows up only after its first frame. A slide started right away would
            // have spent its fast opening part before anyone could see it.
            val arrival =
                page.doOnPreDraw {
                    page
                        .animate()
                        .translationX(0f)
                        .setStartDelay(SHOW_DELAY_MS)
                        .setDuration(NavIndicatorMath.TRANSITION_MS.toLong())
                        .setInterpolator(MotionUtils.EMPHASIZED_DECELERATE)
                        .start()
                }
            page.setTag(R.id.tag_nav_arrival, arrival)
        }
    }

    /** Sends the page being left the other way while the new window fades in over it. */
    fun slideOut(
        content: ViewGroup,
        direction: Int,
    ) {
        if (direction == 0 || ShizukuSettings.getAnimationDurationScale() <= 0f) return
        val end = -offset(content, direction)
        pages(content).forEach { page ->
            dropArrival(page)
            page
                .animate()
                .translationX(end)
                .setStartDelay(0)
                .setDuration(LEAVE_MS)
                .setInterpolator(MotionUtils.EMPHASIZED_ACCELERATE)
                .start()
        }
    }

    /** A slide still waiting for its first frame would undo the page's next move. */
    private fun dropArrival(page: View) {
        (page.getTag(R.id.tag_nav_arrival) as? androidx.core.view.OneShotPreDrawListener)?.removeListener()
        page.setTag(R.id.tag_nav_arrival, null)
    }

    /** Puts a page that was slid out back in place, for when it is shown again. */
    fun reset(content: ViewGroup) {
        pages(content).forEach {
            dropArrival(it)
            it.animate().cancel()
            it.translationX = 0f
        }
    }
}
