package af.shizuku.manager.service

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.ReconnectTrigger
import af.shizuku.manager.utils.ShizukuIssues
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ShizukuStateMachine.State
import af.shizuku.manager.utils.UserStopFlag
import android.app.Application
import android.content.Intent
import android.os.Binder
import android.os.Looper
import io.mockk.every
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import rikka.shizuku.Shizuku
import java.time.Duration

/**
 * When the Watchdog starts the server again, and when it must not. The real service runs; only the
 * start itself, the network check and the server's binder are fake. Its waits run on the main
 * looper, so the tests skip them; cooldowns compare the wall clock, so [lastRestartWas] moves that.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WatchdogServiceRestartTest {
    private lateinit var app: Application
    private lateinit var controller: ServiceController<WatchdogService>
    private val service get() = controller.get()

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        ShizukuApplication::class.java
            .getDeclaredField("appContext")
            .apply { isAccessible = true }
            .set(null, app)
        ShizukuSettings.initialize(app)
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .commit()
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        mockkObject(ShizukuReceiverStarter)
        every { ShizukuReceiverStarter.start(any(), any()) } just runs
        mockkObject(ShizukuIssues)
        every { ShizukuIssues.droppedWithNetwork(any()) } returns false
        ReconnectTrigger.restartWhenBack = false
        ShizukuStateMachine.resetForTesting()
        binder(true)
        ShizukuStateMachine.set(State.RUNNING)
        controller = Robolectric.buildService(WatchdogService::class.java).create()
        after(0)
    }

    @After
    fun tearDown() {
        controller.destroy()
        binder(false)
        ShizukuStateMachine.resetForTesting()
        unmockkAll()
    }

    private fun binder(up: Boolean) =
        Shizuku::class.java
            .getDeclaredField("binder")
            .apply { isAccessible = true }
            .set(null, if (up) Binder() else null)

    private fun after(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun serverDies() {
        binder(false)
        ShizukuStateMachine.set(State.CRASHED)
        after(0)
    }

    private fun serverComesBack() {
        binder(true)
        ShizukuStateMachine.set(State.RUNNING)
        after(0)
    }

    private fun lastRestartWas(msAgo: Long) =
        WatchdogService::class.java
            .getDeclaredField("lastRestartMs")
            .apply { isAccessible = true }
            .setLong(service, System.currentTimeMillis() - msAgo)

    private fun starts(count: Int) = verify(exactly = count) { ShizukuReceiverStarter.start(any(), any()) }

    private fun reportedStopped(count: Int) = verify(exactly = count) { ShizukuIssues.stoppedIssue(any(), any(), any()) }

    /** One restart that worked, so the next drop falls inside its cooldown. */
    private fun crashedAndRecoveredOnce() {
        serverDies()
        after(2_000)
        starts(1)
        serverComesBack()
    }

    @Test
    fun `a dropped server is started once, after a short grace`() {
        serverDies()
        after(1_000)
        starts(0)
        after(1_000)
        starts(1)
    }

    @Test
    fun `a server that comes back by itself is not started over`() {
        serverDies()
        after(1_000)
        serverComesBack()
        after(200_000)
        starts(0)
    }

    @Test
    fun `a stop by the user stays stopped`() {
        UserStopFlag.mark()
        serverDies()
        after(200_000)
        starts(0)
        reportedStopped(0)
    }

    @Test
    fun `a stop by the user during the grace is honoured`() {
        serverDies()
        UserStopFlag.mark()
        after(200_000)
        starts(0)
        reportedStopped(0)
    }

    @Test
    fun `nothing is started while restarting is turned off`() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, false)
            .commit()
        serverDies()
        after(200_000)
        starts(0)
    }

    @Test
    fun `a restart that never comes back is tried once more, then reported`() {
        serverDies()
        after(2_000)
        starts(1)
        after(WatchdogService.RECOVERY_WAIT_MS)
        starts(2)
        reportedStopped(0)
        after(WatchdogService.RECOVERY_WAIT_MS)
        starts(2)
        reportedStopped(1)
    }

    @Test
    fun `a second drop inside the cooldown is held back, not forgotten`() {
        crashedAndRecoveredOnce()
        serverDies()
        after(5_000)
        starts(1)
        reportedStopped(1)
        after(7_000)
        starts(2)
    }

    @Test
    fun `a USB switch is not counted as a crash and does not wait`() {
        crashedAndRecoveredOnce()
        app.sendBroadcast(Intent("android.hardware.usb.action.USB_STATE"))
        after(0)
        serverDies()
        after(2_000)
        starts(2)
        reportedStopped(0)
    }

    @Test
    fun `losing Wi-Fi starts nothing`() {
        every { ShizukuIssues.droppedWithNetwork(any()) } returns true
        serverDies()
        after(200_000)
        starts(0)
    }

    @Test
    fun `losing Wi-Fi also drops a restart that was being held back`() {
        crashedAndRecoveredOnce()
        serverDies()
        after(2_000)
        serverComesBack()
        every { ShizukuIssues.droppedWithNetwork(any()) } returns true
        serverDies()
        after(200_000)
        starts(1)
    }

    @Test
    fun `a server lost with Wi-Fi is wanted back when Wi-Fi is`() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG, true)
            .commit()
        assertFalse(ReconnectTrigger.watchdogWantsRestart())
        every { ShizukuIssues.droppedWithNetwork(any()) } returns true
        serverDies()
        assertTrue(ReconnectTrigger.watchdogWantsRestart())
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, false)
            .commit()
        assertFalse("restarting was turned off meanwhile", ReconnectTrigger.watchdogWantsRestart())
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, true)
            .commit()
        serverComesBack()
        assertFalse("it is back", ReconnectTrigger.watchdogWantsRestart())
    }

    @Test
    fun `a new restart replaces the one being held back`() {
        crashedAndRecoveredOnce()
        serverDies()
        after(9_500)
        starts(1)
        serverComesBack()
        lastRestartWas(msAgo = 60_000)
        serverDies()
        after(3_000)
        starts(2)
    }

    @Test
    fun `nothing is started once the Watchdog is turned off`() {
        serverDies()
        controller.destroy()
        after(200_000)
        starts(0)
        controller = Robolectric.buildService(WatchdogService::class.java).create()
    }

    @Test
    fun `cooldowns double from 5 s and stop at 5 min`() {
        val seconds = (0..12).map { WatchdogService.backoffMs(it) / 1000 }
        assertEquals(listOf<Long>(5, 10, 20, 40, 80, 160, 300, 300, 300, 300, 300, 300, 300), seconds)
    }
}
