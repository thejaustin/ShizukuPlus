package af.shizuku.manager.widget

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.management.ApplicationManagementActivity
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.view.children
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Editing the bar in place, on the real bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w375dp-h820dp-xxhdpi")
class NavBarEditorTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        val holder =
            runCatching { ShizukuApplication.Companion::class.java.getDeclaredField("appContext") }
                .getOrElse { ShizukuApplication::class.java.getDeclaredField("appContext") }
        holder.isAccessible = true
        holder.set(ShizukuApplication.Companion, app)
        ShizukuSettings.initialize(app)
        ThemeDelegateManager.setDelegate(ThemeDelegateImpl())
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .putBoolean(ShizukuSettings.Keys.KEY_FLOATING_NAV_BAR_ENABLED, true)
            .commit()
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        ShizukuStateMachine.resetForTesting()
        // The screen closes itself when the service is dead.
        ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
        FloatingNavBar.install(app)
    }

    @After
    fun tearDown() {
        FloatingNavBar.finishEditing()
        ShizukuStateMachine.resetForTesting()
    }

    private fun <T> onAppsScreen(block: (ApplicationManagementActivity) -> T): T {
        val screen = Robolectric.buildActivity(ApplicationManagementActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            return block(screen.get())
        } finally {
            screen.pause().stop().destroy()
        }
    }

    private val allKeys = FloatingNavBar.ALL_TABS.map { it.key } - "plugins"

    private val editor: NavBarEditor
        get() =
            FloatingNavBar::class.java
                .getDeclaredField("editor")
                .apply { isAccessible = true }
                .get(FloatingNavBar) as NavBarEditor

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun bar(activity: ApplicationManagementActivity) = activity.findViewById<BottomNavigationView>(R.id.floating_nav)

    private fun tabs(activity: ApplicationManagementActivity): List<View> {
        val nav = bar(activity)
        return nav.menu.children
            .map { nav.findViewById<View>(it.itemId) }
            .toList()
    }

    private fun trembling(activity: ApplicationManagementActivity) =
        tabs(activity).any {
            it.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container)?.getTag(R.id.tag_nav_wiggle) != null
        }

    private fun touch(
        view: View,
        action: Int,
        rawX: Float,
        rawY: Float,
    ) {
        val at = IntArray(2).also { view.getLocationOnScreen(it) }
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, rawX, rawY, 0)
        event.offsetLocation(-at[0].toFloat(), -at[1].toFloat())
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun swapPending(): String {
        while (!editor.state.isFull) {
            val off = allKeys.first { it !in editor.state.keys }
            editor.apply(editor.state.add(off))
        }
        val waiting = allKeys.first { it !in editor.state.keys }
        editor.apply(editor.state.add(waiting))
        idle(50)
        assertEquals(waiting, editor.state.pendingReplace)
        return waiting
    }

    @Test
    fun `Enter on a tab finishes a waiting swap`() =
        onAppsScreen { activity ->
            FloatingNavBar.edit(activity)
            idle(500)
            val waiting = swapPending()
            val first = editor.state.keys.first()
            val tab = tabs(activity).first()
            // Only a focused tab gets keys.
            tab.isFocusableInTouchMode = true
            assertTrue(tab.requestFocus())
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                assertTrue(tab.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER)))
            }
            idle(50)
            assertEquals(waiting, editor.state.keys.first())
            assertFalse(first in editor.state.keys)
        }

    @Test
    fun `tabs stop trembling when editing ends in the middle of a swap`() =
        onAppsScreen { activity ->
            FloatingNavBar.edit(activity)
            idle(500)
            swapPending()
            assertTrue("a waiting swap makes the tabs tremble", trembling(activity))
            FloatingNavBar.finishEditing()
            idle(50)
            assertFalse(trembling(activity))
        }

    private fun dragFirstTabToSecond(activity: ApplicationManagementActivity) {
        val (first, second) = tabs(activity)
        val at = IntArray(2).also { first.getLocationOnScreen(it) }
        val x = at[0] + first.width / 2f
        val y = at[1] + first.height / 2f
        touch(first, MotionEvent.ACTION_DOWN, x, y)
        touch(first, MotionEvent.ACTION_MOVE, x + first.width / 2f, y)
        touch(first, MotionEvent.ACTION_MOVE, x + second.left - first.left, y)
        touch(first, MotionEvent.ACTION_UP, x + second.left - first.left, y)
    }

    @Test
    fun `a dragged tab is saved in its new place`() =
        onAppsScreen { activity ->
            FloatingNavBar.edit(activity)
            idle(500)
            val before = editor.state.keys
            dragFirstTabToSecond(activity)
            idle(3_000)
            assertEquals(listOf(before[1], before[0]) + before.drop(2), editor.state.keys)
        }

    @Test
    fun `undo while a dragged tab settles moves no other tab`() =
        onAppsScreen { activity ->
            FloatingNavBar.edit(activity)
            idle(500)
            val original = editor.state.keys
            editor.apply(editor.state.move(0, original.lastIndex))
            idle(500)
            assertNotEquals(original, editor.state.keys)
            dragFirstTabToSecond(activity)
            editor.apply(editor.state.undo())
            idle(3_000)
            assertEquals(original, editor.state.keys)
        }
}
