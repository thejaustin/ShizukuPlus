package af.shizuku.manager.settings

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.doctor.StartFailureLog
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.DeactivationAdvisor
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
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

/** A problem Service Doctor can fix is no use without its button: these rows were listed without one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ServiceDoctorButtonsTest {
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
            .commit()
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        ShizukuStateMachine.resetForTesting()
    }

    @After
    fun tearDown() = ShizukuStateMachine.resetForTesting()

    /** The label of the button on the row called [title] on the real screen, or null when it has none. */
    private fun buttonFor(title: Int): String? {
        val screen = Robolectric.buildActivity(ServiceDoctorActivity::class.java).setup()
        try {
            val adapter = { screen.get().findViewById<RecyclerView>(R.id.check_list).adapter!! }
            val deadline = System.currentTimeMillis() + 30_000
            while (adapter().itemCount == 0) {
                check(System.currentTimeMillis() < deadline) { "timed out waiting for the checks" }
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val parent = screen.get().findViewById<ViewGroup>(R.id.check_list)
            for (i in 0 until adapter().itemCount) {
                val row = adapter().createViewHolder(parent, adapter().getItemViewType(i))
                adapter().bindViewHolder(row, i)
                if (row.itemView.findViewById<TextView>(R.id.title).text != app.getString(title)) continue
                val button = row.itemView.findViewById<TextView>(R.id.btn_fix)
                return button.text.toString().takeIf { button.visibility == View.VISIBLE }
            }
            error("no such row")
        } finally {
            screen.pause().stop().destroy()
        }
    }

    @Test
    fun automaticRestartCanBeTurnedOn() {
        DeactivationAdvisor.recordUnexpectedDrop()
        assertEquals(app.getString(R.string.doctor_action_turn_on), buttonFor(R.string.doctor_check_auto_restart))
    }

    @Test
    fun aStartThatNeverFindsThePortCanBeFixed() {
        ShizukuSettings.setTcpMode(false)
        repeat(2) { StartFailureLog.record(StartFailureLog.Kind.MDNS_TIMEOUT) }
        assertEquals(app.getString(R.string.doctor_button_fix), buttonFor(R.string.doctor_check_port_discovery))
    }

    @Test
    fun aBrokenAdbKeyCanBeFixed() {
        StartFailureLog.record(StartFailureLog.Kind.ADB_KEY)
        assertEquals(app.getString(R.string.doctor_button_fix), buttonFor(R.string.doctor_check_adb_key))
    }
}
