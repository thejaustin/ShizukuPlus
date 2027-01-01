package af.shizuku.manager.service

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.ShizukuIssues
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ShizukuStateMachine.State
import af.shizuku.manager.utils.UsbModeGuard
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

/** When the Watchdog says "Shizuku+ stopped": after a real crash, and only while it is still down. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WatchdogDropReportTest {
    private lateinit var app: Application
    private lateinit var watchdog: ServiceController<WatchdogService>

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        val holder =
            runCatching { ShizukuApplication.Companion::class.java.getDeclaredField("appContext") }
                .getOrElse { ShizukuApplication::class.java.getDeclaredField("appContext") }
        holder.isAccessible = true
        holder.set(ShizukuApplication.Companion, app)
        ShizukuSettings.initialize(app)
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .commit()
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        ShizukuStateMachine.resetForTesting()
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG, true)
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, true)
            .commit()
        ShizukuIssues.clear(app, ShizukuIssues.KEY_STOPPED)
        // Left over from another test's USB fix, it would excuse every drop here.
        field(UsbModeGuard::class.java, "ownSwitchMs").setLong(null, 0L)
        lock(false)
        ShizukuStateMachine.set(State.RUNNING)
        watchdog = Robolectric.buildService(WatchdogService::class.java).create()
        pass(0)
    }

    @After
    fun tearDown() {
        watchdog.destroy()
        ShizukuIssues.clear(app, ShizukuIssues.KEY_STOPPED)
        ShizukuStateMachine.resetForTesting()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun lock(locked: Boolean) =
        shadowOf(app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setKeyguardLocked(locked)

    private fun server(state: State) {
        ShizukuStateMachine.set(state)
        pass(0)
    }

    private fun saysStopped() = ShizukuIssues.top()?.key == ShizukuIssues.KEY_STOPPED

    /** Two drops in a row: the Watchdog holds the second restart back and says it stopped. */
    private fun crashTwice() {
        server(State.CRASHED)
        server(State.RUNNING)
        server(State.CRASHED)
    }

    @Test
    fun aServerThatStaysDownIsReported() {
        crashTwice()
        pass(1_100)
        assertTrue(saysStopped())
    }

    @Test
    fun aServerThatCameBackMeanwhileIsNot() {
        crashTwice()
        pass(500)
        server(State.RUNNING)
        pass(600)
        assertFalse(saysStopped())
    }

    @Test
    fun anOldLockDoesNotExcuseALaterCrash() {
        // This phone's USB mode is known to stop the server at a lock.
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString("usb_default_mode_seen", "MTP")
            .putString("usb_default_mode_proven", "MTP")
            .commit()
        assertNotNull(UsbModeGuard.knownConflict())

        server(State.CRASHED)
        pass(1_100)
        lock(true)
        server(State.RUNNING)
        // A minute later:
        field(WatchdogService::class.java, "lastScreenChangeMs").run {
            setLong(watchdog.get(), getLong(watchdog.get()) - 60_000)
        }
        server(State.CRASHED)
        pass(1_100)
        assertTrue(saysStopped())
    }

    private fun field(
        owner: Class<*>,
        name: String,
    ) = owner.getDeclaredField(name).apply { isAccessible = true }
}
