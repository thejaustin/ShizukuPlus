package af.shizuku.manager.screenshots

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.settings.CollapsiblePreferenceCategory
import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DRAFT, record-only UI snapshots. They are written to manager/build/outputs/roborazzi/ and uploaded
 * by the `ui-screenshots` CI job; nothing here asserts or compares, so a visual diff never fails CI.
 * Excluded from the normal unit-tests job (see manager/build.gradle, -PuiScreenshots).
 *
 * Not yet run anywhere: expect to iterate on the first CI run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp-xxhdpi")
class UiScreenshotTest {
    private fun themed(night: Boolean): Context {
        RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
        val app = RuntimeEnvironment.getApplication()
        ShizukuSettings.initialize(app)
        return ContextThemeWrapper(app, R.style.AppTheme)
    }

    /** Lays [content] out on a surface-coloured 360dp-wide frame, like it would sit on a screen. */
    private fun frame(
        ctx: Context,
        content: View,
    ): View {
        val surface = android.util.TypedValue()
        ctx.theme.resolveAttribute(com.google.android.material.R.attr.colorSurface, surface, true)
        val dp = ctx.resources.displayMetrics.density
        val root = FrameLayout(ctx)
        root.setBackgroundColor(surface.data)
        val pad = (16 * dp).toInt()
        root.setPadding(pad, pad, pad, pad)
        root.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val w = (360 * dp).toInt()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        return root
    }

    private fun serverStatusCard(ctx: Context): View {
        val card = LayoutInflater.from(ctx).inflate(R.layout.home_server_status, null, false)
        // Fake data in the "running" state; the real holder (HomeAdapter) is not needed for layout.
        card.findViewById<ImageView>(android.R.id.icon).setImageResource(R.drawable.ic_server_ok_24)
        card.findViewById<TextView>(android.R.id.text1).text = "Running (version 13)"
        card.findViewById<TextView>(android.R.id.text2).text = "Started via Wireless debugging"
        card.findViewById<View>(R.id.btn_activity_log).visibility = View.VISIBLE
        card.findViewById<View>(R.id.btn_diagnostics).visibility = View.VISIBLE
        return card
    }

    /** Real [CollapsiblePreferenceCategory] bound through the real preference adapter, collapsed. */
    private fun categoryHeader(
        ctx: Context,
        checked: Int,
        total: Int,
    ): View {
        val pm = PreferenceManager(ctx)
        val screen = pm.createPreferenceScreen(ctx)
        val category = CollapsiblePreferenceCategory(ctx)
        category.title = "Behavior"
        category.key = "cat_behavior_$checked"
        category.icon = ctx.getDrawable(R.drawable.ic_monitor_heart_24)
        screen.addPreference(category)
        repeat(total) { i ->
            val sw = SwitchPreferenceCompat(ctx)
            sw.key = "sw_${checked}_$i"
            sw.title = "Option ${i + 1}"
            category.addPreference(sw)
            sw.isChecked = i < checked
        }
        val adapter = PreferenceGroupAdapter(screen)
        val parent = FrameLayout(ctx)
        val holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0))
        adapter.onBindViewHolder(holder, 0)
        return holder.itemView
    }

    private fun shoot(
        name: String,
        night: Boolean,
        build: (Context) -> View,
    ) {
        val ctx = themed(night)
        frame(ctx, build(ctx)).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun serverStatus_running_light() = shoot("home_server_status_running_light", false, ::serverStatusCard)

    @Test fun serverStatus_running_dark() = shoot("home_server_status_running_dark", true, ::serverStatusCard)

    @Test fun categoryHeaders_light() = headers(false)

    @Test fun categoryHeaders_dark() = headers(true)

    /** 0, 1 and all-active headers stacked in one image so chip/icon-backing differences sit side by side. */
    private fun headers(night: Boolean) =
        shoot("settings_category_headers_${if (night) "dark" else "light"}", night) { ctx ->
            android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(categoryHeader(ctx, 0, 3))
                addView(categoryHeader(ctx, 1, 3))
                addView(categoryHeader(ctx, 3, 3))
            }
        }
}
