package af.shizuku.manager.worker

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbAuthWait
import af.shizuku.manager.adb.AdbPortProber
import af.shizuku.manager.adb.AdbStarter
import af.shizuku.manager.adb.AdbdWatch
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.starter.Starter
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.NetworkTrust
import af.shizuku.manager.utils.ShizukuIssues
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ShizukuStateMachine.State
import android.app.Application
import android.os.Binder
import android.provider.Settings
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import rikka.shizuku.Shizuku
import java.io.IOException
import java.net.ConnectException

/**
 * How a background start over a fixed TCP port ends: done, tried again later, or given up. The
 * worker runs for real; adbd, the starter command and the network check are fake. The prompt rules
 * are in the harness scenarios.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AdbStartWorkerStartTest {
    private lateinit var app: Application
    private val watch = mockk<AdbdWatch>(relaxed = true)

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        ShizukuApplication::class.java
            .getDeclaredField("appContext")
            .apply { isAccessible = true }
            .set(null, app)
        Starter.initialize(app)
        ShizukuSettings.initialize(app)
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .putBoolean(ShizukuSettings.Keys.KEY_TCP_MODE, true)
            .commit()
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        AdbAuthWait.resetForTesting()
        binder(false)
        ShizukuStateMachine.resetForTesting()
        // Skips the settling delay after a reboot.
        Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, 1)

        mockkObject(ShizukuReceiverStarter, AdbPortProber, AdbdWatch.Companion, AdbStarter, Starter, ShizukuIssues)
        every { ShizukuReceiverStarter.refreshNotification(any()) } just runs
        every { AdbPortProber.isPortOpen(any(), any()) } returns true
        every { AdbdWatch.open(any()) } returns watch
        every { watch.isGone() } returns false
        coEvery { AdbStarter.startAdb(any(), any(), any(), any(), any(), any()) } just runs
        coEvery { Starter.waitForBinder(any(), any()) } returns true
        every { ShizukuIssues.report(any(), any()) } just runs
    }

    @After
    fun tearDown() {
        unmockkAll()
        binder(false)
        ShizukuStateMachine.resetForTesting()
    }

    private fun binder(up: Boolean) =
        Shizuku::class.java
            .getDeclaredField("binder")
            .apply { isAccessible = true }
            .set(null, if (up) Binder() else null)

    private fun run(attempt: Int = 1): Result =
        runBlocking {
            TestListenableWorkerBuilder
                .from(app, AdbStartWorker::class.java)
                .setRunAttemptCount(attempt)
                .build()
                .doWork()
        }

    private fun startCommands(count: Int) = coVerify(exactly = count) { AdbStarter.startAdb(any(), any(), any(), any(), any(), any()) }

    private fun startFails(e: Exception) = coEvery { AdbStarter.startAdb(any(), any(), any(), any(), any(), any()) } throws e

    private fun onUntrustedNetwork(
        reason: NetworkTrust.Reason,
        ssid: String?,
    ) {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString(NetworkTrust.KEY_MODE, NetworkTrust.MODE_TRUSTED)
            .commit()
        mockkStatic(NetworkTrust::class)
        every { NetworkTrust.assess(any()) } returns NetworkTrust.Assessment(NetworkTrust.Verdict.UNTRUSTED, reason, ssid)
    }

    @Test
    fun `an open port starts the server directly`() {
        assertEquals(Result.success(), run())
        startCommands(1)
    }

    @Test
    fun `adbd restarting during the start starts again at once`() {
        coEvery { Starter.waitForBinder(any(), any()) } returnsMany listOf(false, true)
        assertEquals(Result.success(), run())
        startCommands(2)
    }

    @Test
    fun `a connection cut by adbd restarting is not a failure`() {
        every { watch.isGone() } returns true
        coEvery { AdbStarter.startAdb(any(), any(), any(), any(), any(), any()) } throws IOException("reset") andThen Unit
        assertEquals(Result.success(), run())
        startCommands(2)
    }

    @Test
    fun `an adbd that keeps restarting gets three tries and a last one`() {
        coEvery { Starter.waitForBinder(any(), any()) } returnsMany listOf(false, false, false, true)
        assertEquals(Result.success(), run())
        startCommands(4)
    }

    @Test
    fun `a refused connection is tried again later, without an alert`() {
        startFails(ConnectException("refused"))
        assertEquals(Result.retry(), run())
        startCommands(1)
        verify(exactly = 0) { ShizukuIssues.report(any(), any()) }
    }

    @Test
    fun `a connection refused five times over alerts the user`() {
        startFails(ConnectException("refused"))
        assertEquals(Result.retry(), run(attempt = 5))
        verify(exactly = 1) { ShizukuIssues.report(any(), match { it.key == ShizukuIssues.KEY_START_FAILED }) }
    }

    @Test
    fun `an unexpected failure alerts at once`() {
        startFails(IllegalStateException("boom"))
        assertEquals(Result.retry(), run())
        verify(exactly = 1) { ShizukuIssues.report(any(), match { it.key == ShizukuIssues.KEY_START_FAILED }) }
    }

    @Test
    fun `an error after the server came up counts as started`() {
        coEvery { AdbStarter.startAdb(any(), any(), any(), any(), any(), any()) } answers {
            binder(true)
            throw ConnectException("closed")
        }
        assertEquals(Result.success(), run())
    }

    @Test
    fun `a failed start does not leave the service shown as starting`() {
        ShizukuStateMachine.set(State.STARTING)
        startFails(ConnectException("refused"))
        run()
        assertEquals(State.STOPPED, ShizukuStateMachine.get())
    }

    @Test
    fun `an untrusted network blocks the start`() {
        onUntrustedNetwork(NetworkTrust.Reason.OPEN_NETWORK, ssid = "Cafe")
        assertEquals(Result.retry(), run())
        startCommands(0)
    }

    @Test
    fun `a network whose name cannot be read yet does not block the start`() {
        onUntrustedNetwork(NetworkTrust.Reason.NOT_TRUSTED, ssid = null)
        assertEquals(Result.success(), run())
        startCommands(1)
    }
}
