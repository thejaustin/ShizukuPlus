package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Builds and draws the What's New timeline and the update popup with the app's theme, so a layout
 * that can't inflate fails here. The pictures land in build/reports/whats-new for a look in CI.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h900dp-xhdpi")
class WhatsNewRenderTest {
    private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)

    private val releases =
        listOf(
            ReleaseItem("13.7.0.r3600", "2026-12-26T00:00:00Z", notes("Free-form, per app", "Personal data, per app", "No more jumpy cards"), true),
            ReleaseItem("13.7.0.r3500", "2026-12-07T00:00:00Z", notes("Pick your repairs", "Limits that hold up", "Fewer freezes"), true),
            ReleaseItem("13.7.0.r3400", "2026-11-20T00:00:00Z", notes("One-tap sorting", "Private copy", "Tall fonts fit"), false),
        )

    @Before
    fun setUp() = ShizukuSettings.initialize(RuntimeEnvironment.getApplication())

    private fun notes(
        feature: String,
        security: String,
        fix: String,
    ) = """
        ## What's new

        ### ✨ Features
        - **$feature** — You get this now, and here is a second sentence so the row has to wrap. <!--try: changelog_style-->
        - **$feature (experimental)** — Try it early.

        ### 🔒 Security & Privacy
        - **$security** — Your stuff stays yours.

        ### 🛠 Fixes & Improvements
        - **$fix** — It works again. <!--labels: fix, security-->

        ### 🎨 Look & Feel
        - **Look of $feature** — Matches the rest.
        """.trimIndent()

    private fun draw(
        view: View,
        name: String,
    ) {
        val width = context.resources.displayMetrics.widthPixels
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(width * 4, View.MeasureSpec.AT_MOST),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertTrue("$name has no height", view.measuredHeight > 0)
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, 0))
        view.draw(canvas)
        val out = File("build/reports/whats-new/$name.png").apply { parentFile?.mkdirs() }
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun popupShowsHighlightsThenOpensACategory() {
        val root = LayoutInflater.from(context).inflate(R.layout.dialog_update_summary, FrameLayout(context), false)
        val shown = runBlocking { UpdateSummaryBinder(root).bind(releases) }
        assertTrue(shown)
        draw(root, "popup")

        val tiles = root.findViewById<ChangeDigestView>(R.id.digest).getChildAt(0) as android.view.ViewGroup
        // New, security, privacy, fixes and look: too many for one row with names under them.
        assertEquals(listOf(3, 2), (0 until tiles.childCount).map { (tiles.getChildAt(it) as android.view.ViewGroup).childCount })
        val tile = (tiles.getChildAt(0) as android.view.ViewGroup).getChildAt(1)
        (sequenceOf(tile) + (tile as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).asSequence().map(g::getChildAt) }.orEmpty())
            .first { it.hasOnClickListeners() }
            .performClick()
        draw(root, "popup-category")
    }

    @Test
    fun highlightsCanBeReadWithoutATapEvenWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        val large = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val root = LayoutInflater.from(large).inflate(R.layout.dialog_update_summary, FrameLayout(large), false)
        assertTrue(runBlocking { UpdateSummaryBinder(root).bind(releases) })
        draw(root, "popup-large-text")
        val details = arrayListOf<View>()
        root.findViewById<ChangeDigestView>(R.id.digest).findViewsWithText(details, "You get this now", View.FIND_VIEWS_WITH_TEXT)
        assertTrue("no highlight shows its text", details.any { it.isShown || it.visibility == View.VISIBLE && it.height > 0 })
    }

    @Test
    fun timelineDrawsSummaryAndReleases() {
        val parsed = releases.map { TimelineRelease.from(it) }
        val rows =
            listOf(TimelineRow.Summary("13.7.0.r3400", "13.7.0.r3600", "2 new releases · 10 changes", ReleaseDigest.of(parsed.take(2)))) +
                ChangelogTimelineAdapter.releaseRows(parsed, lineStartsAbove = false, lineGoesOn = false, showMonths = true)
        // Two releases in December, one in November: a heading each, not one per release.
        assertEquals(listOf("December 2026", "November 2026"), rows.filterIsInstance<TimelineRow.Month>().map { it.label })
        assertTrue(ChangelogTimelineAdapter.releaseRows(parsed.take(2), false, false, true).none { it is TimelineRow.Month })
        for (open in listOf(false, true)) {
            val adapter = ChangelogTimelineAdapter(onLink = {}, onRetryOlder = {})
            adapter.submit(rows, openSections = open)
            val list = RecyclerView(context)
            list.layoutManager = LinearLayoutManager(context)
            list.adapter = adapter
            draw(list, if (open) "timeline-open" else "timeline")
            assertEquals(rows.size, adapter.itemCount)
        }
    }
}
