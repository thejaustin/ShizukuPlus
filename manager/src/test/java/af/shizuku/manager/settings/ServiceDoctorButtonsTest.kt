package af.shizuku.manager.settings

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.doctor.ServiceDoctor
import af.shizuku.manager.doctor.StartFailureLog
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.DeactivationAdvisor
import af.shizuku.manager.utils.DeviceOptimizer
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowBuild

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
    fun tearDown() {
        ShadowBuild.reset()
        ShizukuStateMachine.resetForTesting()
    }

    /** Every row on the real screen, by title, with the label of its button or null when it has none. */
    private fun rows(): Map<String, String?> {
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
            return (0 until adapter().itemCount).associate { i ->
                val row = adapter().createViewHolder(parent, adapter().getItemViewType(i))
                adapter().bindViewHolder(row, i)
                val button = row.itemView.findViewById<TextView>(R.id.btn_fix)
                row.itemView
                    .findViewById<TextView>(R.id.title)
                    .text
                    .toString() to button.text.toString().takeIf { button.visibility == View.VISIBLE }
            }
        } finally {
            screen.pause().stop().destroy()
        }
    }

    private fun buttonFor(title: Int): String? {
        val rows = rows()
        check(app.getString(title) in rows) { "no such row" }
        return rows[app.getString(title)]
    }

    /** Whatever the phone, a row that says something is wrong offers a way to deal with it. */
    @Test
    fun everyProblemHasAButtonOnEveryBrand() {
        val missing = mutableListOf<String>()
        for (brand in listOf("google", "samsung", "xiaomi", "oppo", "oneplus", "tcl")) {
            ShadowBuild.setManufacturer(brand)
            ShadowBuild.setBrand(brand)
            val problems =
                runBlocking { ServiceDoctor.runFullDiagnostics(app) }.checks.filter { !it.ok }
            check(problems.isNotEmpty())
            val rows = rows()
            problems.filter { rows[it.title] == null }.forEach { missing += "$brand: ${it.id}" }
        }
        assertEquals(emptyList<String>(), missing)
    }

    /** The row counts as fine, since the limit doesn't touch the service, but its text promises a Fix. */
    @Test
    fun theBackgroundCommandLimitCanBeLifted() {
        mockkObject(DeviceOptimizer)
        try {
            every { DeviceOptimizer.phantomLimitLifted() } returns false
            assertEquals(app.getString(R.string.doctor_button_fix), buttonFor(R.string.doctor_check_phantom_process))
            every { DeviceOptimizer.phantomLimitLifted() } returns true
            assertEquals(null, buttonFor(R.string.doctor_check_phantom_process))
        } finally {
            unmockkObject(DeviceOptimizer)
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
