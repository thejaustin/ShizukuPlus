package af.shizuku.manager.settings

import android.os.Bundle

/**
 * Process-scoped memory of where each settings page was scrolled, and which pages were open.
 *
 * Pages remember their place by the preference at the top of the screen rather than a raw
 * position, so rows that appear or disappear above it (dropdowns, dependent switches) don't shift
 * the view. This outlives an activity recreate (a toggle that re-themes the screen) and, behind
 * the "Return to where you were" experiment, an activity that Home's CLEAR_TOP navigation closed.
 */
internal object SettingsScrollMemory {
    class Anchor(
        val prefKey: String?,
        val position: Int,
        val offset: Int,
    )

    class Page(
        val fragmentClass: String,
        val args: Bundle?,
    )

    private val anchors = HashMap<String, Anchor>()

    /** Sub-pages currently open on top of the Settings home, outermost first. */
    val pages = ArrayList<Page>()

    fun save(
        page: String,
        anchor: Anchor,
    ) {
        anchors[page] = anchor
    }

    fun anchor(page: String): Anchor? = anchors[page]

    /** A page opened fresh from its parent starts at the top, not where it was last left. */
    fun forget(page: String) {
        anchors.remove(page)
    }

    fun clearAnchors() = anchors.clear()
}
