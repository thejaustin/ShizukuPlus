package af.shizuku.manager.management

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import af.shizuku.manager.widget.FloatingNavBar
import android.app.Application
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w375dp-h820dp-xxhdpi")
class AppsScreenLayoutTest {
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
    fun tearDown() = ShizukuStateMachine.resetForTesting()

    private fun <T> onAppsScreen(block: (ApplicationManagementActivity) -> T): T {
        val screen = Robolectric.buildActivity(ApplicationManagementActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            return block(screen.get())
        } finally {
            screen.pause().stop().destroy()
        }
    }

    private fun relayout(root: View) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY),
        )
        root.layout(root.left, root.top, root.right, root.bottom)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The status bar's height was added by the base class and by the layout, leaving an empty band (#787). */
    @Test
    fun `the header makes room for the status bar once`() =
        onAppsScreen { activity ->
            val statusBar = 120
            val root = activity.findViewById<ViewGroup>(R.id.coordinator_root)
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBar, 0, 0))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(root, insets)
            relayout(root)
            val toolbar = activity.findViewById<View>(R.id.toolbar)
            val content = Rect(0, toolbar.paddingTop, toolbar.width, toolbar.height)
            root.offsetDescendantRectToMyCoords(toolbar, content)
            assertEquals(statusBar, content.top)
        }

    /** Every label must have room for its whole text line, tails of g and p included (#700). */
    @Test
    fun `navigation bar labels are never cut at the bottom`() {
        // Three-button navigation: Material's bar pads itself by it inside our fixed height.
        val navigationArea = 144
        val cut = mutableListOf<String>()
        var checked = 0
        for (scale in listOf(1f, 1.1f, 1.3f, 2f)) {
            RuntimeEnvironment.setFontScale(scale)
            for (style in listOf("floating", "docked", "compact", "capsule")) {
                for (mode in listOf("labeled", "selected", "auto")) {
                    for (expressive in listOf(false, true)) {
                        FloatingNavBar.setStyle(style)
                        ShizukuSettings
                            .getPreferences()
                            .edit()
                            .putString(ShizukuSettings.Keys.KEY_FLOATING_NAV_LABEL_MODE, mode)
                            .putBoolean(ShizukuSettings.Keys.KEY_EXPRESSIVE_CONTROLS_PREVIEW, expressive)
                            .commit()
                        onAppsScreen { activity ->
                            val bar = activity.findViewById<ViewGroup>(R.id.floating_nav)
                            val insets =
                                WindowInsetsCompat
                                    .Builder()
                                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationArea))
                                    .build()
                            val window = activity.window.decorView
                            ViewCompat.dispatchApplyWindowInsets(window, insets)
                            relayout(window)
                            for (label in labels(bar)) {
                                checked++
                                val box = Rect(0, 0, label.width, label.height)
                                bar.offsetDescendantRectToMyCoords(label, box)
                                val textBottom = box.top + label.totalPaddingTop + label.layout.getLineDescent(0) + label.layout.getLineBaseline(0)
                                var limit = bar.height
                                var parent = label.parent
                                while (parent is ViewGroup && parent !== bar) {
                                    if (parent.clipChildren) {
                                        val p = Rect(0, 0, parent.width, parent.height)
                                        bar.offsetDescendantRectToMyCoords(parent, p)
                                        limit = minOf(limit, p.bottom)
                                    }
                                    parent = parent.parent
                                }
                                limit = minOf(limit, box.bottom)
                                if (textBottom > limit) cut += "$style/$mode/expressive=$expressive/${scale}x ${label.text}: ${textBottom - limit}px"
                            }
                        }
                    }
                }
            }
        }
        check(checked > 100) { "only $checked labels were on screen" }
        assertEquals("", cut.joinToString("\n"))
    }

    private fun labels(view: View): List<TextView> =
        when {
            view.visibility != View.VISIBLE -> emptyList()
            view is TextView -> listOf(view).filter { it.alpha > 0f && it.layout != null && it.text.isNotEmpty() }
            view is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
            else -> emptyList()
        }
}
