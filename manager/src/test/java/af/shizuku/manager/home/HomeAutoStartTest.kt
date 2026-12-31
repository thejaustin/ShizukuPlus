package af.shizuku.manager.home

import af.shizuku.manager.MainActivity
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbAuthWait
import af.shizuku.manager.adb.AdbPortProber
import af.shizuku.manager.harness.ScreenHarness
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ShizukuStateMachine.State
import af.shizuku.manager.utils.UserStopFlag
import af.shizuku.manager.worker.AdbStartWorker
import android.Manifest
import android.app.Application
import android.os.Binder
import com.airbnb.mvrx.Mavericks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import moe.shizuku.server.IShizukuService
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemProperties
import rikka.shizuku.Shizuku
import java.time.Duration

/** When opening Home starts the service by itself, and when it must not. The screen is real; the start is fake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeAutoStartTest {
    private lateinit var app: Application
    private var home: ActivityController<MainActivity>? = null

    /** Everything auto-reconnect asks for; each test takes one thing away. */
    @Before
    fun setUp() {
        // Frames follow the test's clock. Left alone, idling draws Home's looping animation for minutes.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        app = ScreenHarness.start()
        Mavericks.initialize(app)
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .putBoolean(ShizukuSettings.Keys.KEY_AUTO_RECONNECT_MDNS, true)
            .commit()
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        ShadowSystemProperties.override("service.adb.tcp.port", "5555")
        AdbAuthWait.resetForTesting()
        binder(false)

        mockkObject(AdbStartWorker.Companion, AdbPortProber, AdbAuthWait, ShizukuReceiverStarter, ShizukuStateMachine)
        every { AdbStartWorker.enqueue(any(), any()) } just runs
        every { ShizukuReceiverStarter.start(any(), any()) } just runs
        coEvery { AdbPortProber.findActiveLoopbackPort(any()) } returns -1
        every { ShizukuStateMachine.refreshServerBuild() } just runs
    }

    @After
    fun tearDown() {
        home?.pause()?.stop()?.destroy()
        unmockkAll()
        binder(false)
        ScreenHarness.stop()
    }

    /** What the Shizuku client holds while a server started over ADB runs. */
    private fun binder(up: Boolean) {
        val server = if (up) mockk<IShizukuService>(relaxed = true) { every { uid } returns 2000 } else null
        field("binder").set(null, if (up) Binder() else null)
        field("service").set(null, server)
        field("serverUid").setInt(null, -1)
        field("serverApiVersion").setInt(null, -1)
    }

    private fun field(name: String) = Shizuku::class.java.getDeclaredField(name).apply { isAccessible = true }

    /** Home loads its status on a background thread, so let real time pass as well. */
    private fun settle() =
        repeat(20) {
            ScreenHarness.settle(50)
            Thread.sleep(25)
        }

    private fun openHome() {
        home = Robolectric.buildActivity(MainActivity::class.java).setup()
        settle()
    }

    private fun starts(count: Int) = verify(exactly = count) { AdbStartWorker.enqueue(any(), any()) }

    @Test
    fun startsOnceWhenThePortIsOpen() {
        openHome()
        starts(1)
        home!!.pause().resume()
        settle()
        starts(1)
    }

    @Test
    fun leavesAServiceTheUserStoppedAlone() {
        UserStopFlag.mark()
        openHome()
        starts(0)
    }

    @Test
    fun isOffByDefault() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .remove(ShizukuSettings.Keys.KEY_AUTO_RECONNECT_MDNS)
            .commit()
        openHome()
        starts(0)
    }

    @Test
    fun needsAnOpenPort() {
        ShadowSystemProperties.override("service.adb.tcp.port", "-1")
        openHome()
        starts(0)
    }

    @Test
    fun needsThePermission() {
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        openHome()
        starts(0)
    }

    @Test
    fun isForAdbOnly() {
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ROOT)
        openHome()
        starts(0)
    }

    @Test
    fun doesNotAskAgainAfterAnUnansweredPrompt() {
        every { AdbAuthWait.isUnanswered() } returns true
        openHome()
        starts(0)
    }

    @Test
    fun aServiceThatStopsWhileHomeIsOpenIsNotRestarted() {
        binder(true)
        ShizukuStateMachine.set(State.RUNNING)
        openHome()
        binder(false)
        ShizukuStateMachine.set(State.STOPPED)
        settle()
        starts(0)
    }

    /** The app was updated and the server still runs the old build. */
    private fun oldServerRuns() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_AUTO_RESTART_AFTER_UPDATE, true)
            .commit()
        binder(true)
        ShizukuStateMachine.set(State.RUNNING)
        every { ShizukuStateMachine.isServerVersionSkewed() } returns true
        every { ShizukuStateMachine.mayRestartServerUnasked() } returns true
    }

    private fun serverStarts(count: Int) = verify(exactly = count) { ShizukuReceiverStarter.start(any(), true) }

    @Test
    fun anOldServerIsStoppedAndThenStartedOnce() {
        oldServerRuns()
        openHome()
        verify(exactly = 1) { ShizukuReceiverStarter.stop() }
        serverStarts(0)

        binder(false)
        ShizukuStateMachine.set(State.STOPPED)
        settle()
        serverStarts(1)
        assertFalse("that stop was not the user's", UserStopFlag.isSet())

        // The next stop is somebody else's.
        ShizukuStateMachine.set(State.RUNNING)
        UserStopFlag.mark()
        ShizukuStateMachine.set(State.STOPPED)
        settle()
        serverStarts(1)
        assertTrue(UserStopFlag.isSet())
    }

    @Test
    fun anOldServerThatNeverStopsIsNotStartedLater() {
        oldServerRuns()
        openHome()
        // Closed first: drawing Home for half a minute of clock time takes far longer than that.
        home!!.pause().stop().destroy()
        home = null
        ScreenHarness.settle(31_000)
        binder(false)
        ShizukuStateMachine.set(State.STOPPED)
        settle()
        serverStarts(0)
    }
}
