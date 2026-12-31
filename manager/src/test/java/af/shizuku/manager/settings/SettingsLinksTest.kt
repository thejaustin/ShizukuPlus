package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.harness.ScreenHarness
import android.app.Application
import android.content.Intent
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * A search result or a link from a notice opens the right page, with the group its row is in
 * unfolded. The scroll to the row is not covered: Compose's frame clock starves it in Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
class SettingsLinksTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ScreenHarness.start()
        SettingsSearchEngine.reset()
    }

    @After
    fun tearDown() {
        SettingsSearchEngine.reset()
        ScreenHarness.stop()
    }

    private fun open(key: String): ActivityController<SettingsActivity> =
        Robolectric
            .buildActivity(SettingsActivity::class.java, Intent(app, SettingsActivity::class.java).putExtra("highlight_key", key))
            .setup()
            .also { settle(it) }

    /** The host never sizes the Compose container here, so the list gets a phone's size by hand. */
    private fun settle(c: ActivityController<SettingsActivity>) =
        repeat(8) {
            ScreenHarness.settle(200)
            val list = page(c).listView
            list.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            )
            list.layout(0, 0, 1080, 2000)
        }

    private fun page(c: ActivityController<SettingsActivity>) =
        c.get().supportFragmentManager.findFragmentById(R.id.fragment_container) as BaseSettingsFragment

    private fun rows(page: BaseSettingsFragment): List<String?> {
        val adapter =
            BaseSettingsFragment::class.java
                .getDeclaredField("preferenceAdapter")
                .apply { isAccessible = true }
                .get(page) as PreferenceGroupAdapter
        return (0 until adapter.itemCount).map { adapter.getItem(it)?.key }
    }

    private fun firstVisible(page: BaseSettingsFragment) = (page.listView.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()

    @Test
    fun `every setting search can find opens the page and group its row is in`() {
        val items = ('a'..'z').flatMap { SettingsSearchEngine.search(app, it.toString()) }.distinctBy { it.key }.filter { it.key != null }
        assertTrue("search finds the settings: ${items.size}", items.size > 50)
        val wrong =
            items.mapNotNull { item ->
                val c = open(item.key!!)
                try {
                    val page = page(c)
                    when {
                        // Hidden until another setting is on: the test below follows those.
                        HiddenRows.shownBy(item.key) { false } != null -> null
                        page.javaClass.name != item.fragmentClass -> "${item.key}: opened ${page.javaClass.simpleName}"
                        // This phone can't have it right now.
                        page.findPreference<Preference>(item.key)?.isVisible == false && explained(c) -> null
                        item.key !in rows(page) ->
                            "${item.key} (${page.javaClass.simpleName}): " +
                                "row ${page.findPreference<Preference>(item.key)?.let { "exists, visible=${it.isVisible}" } ?: "missing"}"
                        else -> null
                    }
                } finally {
                    c.pause().stop().destroy()
                }
            }
        assertEquals("links that don't show their row, of ${items.size}", "", wrong.joinToString("\n"))
    }

    /** Opens the link to [key] and says which row the page went to, and whether it explained that. */
    private fun landsOn(key: String): Pair<String?, Boolean> {
        val c = open(key)
        try {
            val page = page(c)
            val asked = page.findPreference<Preference>(key)
            if (asked?.isVisible == true) return key to explained(c)
            val target = HiddenRows.shownBy(key) { page.findPreference<Preference>(it)?.isVisible == false }
            assertTrue("$key: $target is on the page", target in rows(page))
            return target to explained(c)
        } finally {
            c.pause().stop().destroy()
        }
    }

    private fun explained(c: ActivityController<SettingsActivity>): Boolean {
        val text = c.get().findViewById<android.widget.TextView>(com.google.android.material.R.id.snackbar_text)
        return text != null && text.text.startsWith("“")
    }

    @Test
    fun `a link to a hidden row goes to the switch that shows it and says so`() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean("swipe_gestures_enabled", false)
            .commit()
        assertEquals("floating_nav_enabled" to true, landsOn("floating_nav_tabs"))
        assertEquals("swipe_gestures_enabled" to true, landsOn("swipe_left_row"))
        assertEquals("on another page", "experimental_design_themes" to true, landsOn("motion_feel"))
    }

    @Test
    fun `a link to the same row goes straight there once it shows`() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean("floating_nav_enabled", true)
            .commit()
        assertEquals("floating_nav_tabs" to false, landsOn("floating_nav_tabs"))
    }

    @Test
    fun `the setting for a row hidden twice over is the one that shows now`() {
        assertEquals("expressive_shapes", HiddenRows.shownBy("icon_morph_off_shape") { it.startsWith("icon_morph") })
        assertEquals("icon_morph_on_toggle", HiddenRows.shownBy("icon_morph_off_shape") { false })
        assertEquals(null, HiddenRows.shownBy("language") { false })
    }

    @Test
    fun `a page stays where it was scrolled after a rebuild`() {
        val c =
            Robolectric
                .buildActivity(
                    SettingsActivity::class.java,
                    Intent(app, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_INITIAL_FRAGMENT, PersonalizationSettingsFragment::class.java.name),
                ).setup()
        settle(c)
        (page(c).listView.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(8, 0)
        settle(c)
        val top = firstVisible(page(c))
        assertTrue("the page scrolled: $top", top > 0)
        c.recreate()
        settle(c)
        assertEquals(top, firstVisible(page(c)))
        c.pause().stop().destroy()
    }
}
