package af.shizuku.manager

import af.shizuku.manager.home.HomeEditMode
import af.shizuku.manager.home.HomeTitleOnly
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Titles only" card style: in edit mode each card collapses to its icon and title. The title is
 * found by id, so a card whose title had no id kept its summary instead (the Automation, Start
 * via ADB and All-hidden cards). Every Home card layout must keep its title, the largest text on
 * the card, and come back unchanged when edit mode ends.
 */
@RunWith(AndroidJUnit4::class)
class HomeTitleOnlyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme)
    private var savedStyle: String? = null

    @Before
    fun titlesOnlyInEditMode() {
        val prefs = ShizukuSettings.getPreferences()
        savedStyle = prefs.getString(ShizukuSettings.Keys.KEY_HOME_DRAG_STYLE, null)
        prefs.edit().putString(ShizukuSettings.Keys.KEY_HOME_DRAG_STYLE, "compact").commit()
        setEditMode(true)
    }

    @After
    fun restore() {
        setEditMode(false)
        ShizukuSettings
            .getPreferences()
            .edit()
            .apply {
                if (savedStyle == null) remove(ShizukuSettings.Keys.KEY_HOME_DRAG_STYLE) else putString(ShizukuSettings.Keys.KEY_HOME_DRAG_STYLE, savedStyle)
            }.commit()
    }

    @Test
    fun everyCardKeepsItsTitle() {
        val failures = mutableListOf<String>()
        instrumentation.runOnMainSync {
            for ((name, layout) in CARDS) {
                val card = inflateCard(layout)
                val texts = textViews(card).filter { it.visibility == View.VISIBLE }
                val title = texts.maxByOrNull { it.textSize } ?: continue
                val before = allViews(card).associateWith { it.visibility }

                HomeTitleOnly.sync(card)
                if (!shown(title, card)) failures += "$name: title hidden"
                val stillShown = texts.filter { shown(it, card) }
                if (texts.size > 1 && stillShown.size == texts.size) failures += "$name: nothing collapsed"

                HomeTitleOnly.restore(card)
                val changed = before.filter { (v, vis) -> v.visibility != vis }.keys
                if (changed.isNotEmpty()) failures += "$name: ${changed.size} views not restored"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun automationCardShowsTitleNotSummary() {
        instrumentation.runOnMainSync {
            val card = inflateCard(R.layout.home_automation)
            HomeTitleOnly.sync(card)
            assertTrue(shown(card.findViewById(android.R.id.title), card))
            assertEquals(View.GONE, card.findViewById<View>(android.R.id.text1).visibility)
        }
    }

    // isActive has a private setter; edit mode is normally entered by a long press on Home.
    private fun setEditMode(on: Boolean) {
        HomeEditMode::class.java
            .getDeclaredField("isActive")
            .apply { isAccessible = true }
            .setBoolean(null, on)
    }

    private fun inflateCard(layout: Int): ViewGroup {
        val inflater = LayoutInflater.from(context)
        val card = inflater.inflate(R.layout.home_item_container, null, false) as ViewGroup
        inflater.inflate(layout, card.findViewById(R.id.card_content), true)
        return card
    }

    /** Visible here and in every parent up to the card. */
    private fun shown(
        view: View,
        card: View,
    ): Boolean {
        var v: View? = view
        while (v != null && v !== card) {
            if (v.visibility != View.VISIBLE) return false
            v = v.parent as? View
        }
        return true
    }

    private fun allViews(root: View): List<View> =
        if (root is ViewGroup) listOf(root) + (0 until root.childCount).flatMap { allViews(root.getChildAt(it)) } else listOf(root)

    private fun textViews(card: View) = allViews(card.findViewById(R.id.card_content)).filterIsInstance<TextView>().filter { it !is com.google.android.material.button.MaterialButton }

    private companion object {
        val CARDS =
            listOf(
                "all_hidden" to R.layout.home_all_hidden,
                "app_backup" to R.layout.home_app_backup_item,
                "automation" to R.layout.home_automation,
                "device_control" to R.layout.home_device_control_item,
                "extra_step_required" to R.layout.home_extra_step_required,
                "learn_more" to R.layout.home_learn_more,
                "manage_apps" to R.layout.home_manage_apps_item,
                "permission_manager" to R.layout.home_permission_manager_item,
                "shizuku_companion" to R.layout.home_shizuku_companion,
                "start_adb" to R.layout.home_start_adb,
                "start_root" to R.layout.home_start_root,
                "start_wireless_adb" to R.layout.home_start_wireless_adb,
                "terminal" to R.layout.home_terminal,
            )
    }
}
