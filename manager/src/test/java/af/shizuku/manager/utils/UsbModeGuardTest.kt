package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.doctor.ServiceDoctor
import af.shizuku.manager.knowledgebase.KnowledgebaseRegistry
import af.shizuku.manager.service.WatchdogService
import af.shizuku.manager.utils.ShizukuStateMachine.State
import android.app.Application
import android.os.Looper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch

/**
 * A default USB mode that restarts adbd at every lock is reported once it can explain a real drop,
 * goes away when fixed, and stays quiet for someone who wants that mode. The shell is faked through
 * [DeviceOptimizer.runCommandOutputForTesting]; the post-RUNNING block is the real one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UsbModeGuardTest {
    private lateinit var app: Application

    /** The phone's default USB function; null is "No data transfer". */
    private var phoneMode: String? = null
    private var shellAnswers = true

    /** Seconds since adbd started, and since the phone was last locked; the defaults fit a drop right now. */
    private var adbdAge = 2L
    private var lockAge = 2L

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
        ShizukuIssues.clear(app, ShizukuIssues.KEY_USB_MODE)
        ShizukuStateMachine.resetForTesting()
        DeviceOptimizer.runCommandOutputForTesting = { cmd ->
            when {
                !shellAnswers -> null
                cmd == "dumpsys usb" -> dump(phoneMode)
                cmd == UsbModeGuard.READ_EVIDENCE -> evidence()
                cmd.startsWith("svc usb setScreenUnlockedFunctions") -> {
                    phoneMode = null
                    ""
                }
                else -> null
            }
        }
    }

    @After
    fun tearDown() {
        ShizukuIssues.clear(app, ShizukuIssues.KEY_USB_MODE)
        DeviceOptimizer.runCommandOutputForTesting = null
        ShizukuStateMachine.resetForTesting()
    }

    /** The relevant part of the report as an S24 Ultra prints it: no line at all when unset. */
    private fun dump(mode: String?) =
        """
        USB MANAGER STATE (dumpsys usb):
        {
          device_manager={
            handler={
              current_functions_applied=true
        ${mode?.let { "      screen_unlocked_functions=$it" }.orEmpty()}
              screen_locked=false
              connected=false
        """.trimIndent()

    /** As `ps` and `dumpsys usagestats` print it on Android 16. */
    private fun evidence(): String {
        val age = "%02d:%02d:%02d".format(adbdAge / 3600, adbdAge / 60 % 60, adbdAge % 60)
        val lock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(System.currentTimeMillis() - lockAge * 1000)
        return "   $age adbd\n    time=\"$lock\" type=KEYGUARD_SHOWN package=android flags=0x0 \n"
    }

    private fun serverStarted() {
        val latch = CountDownLatch(1)
        ShizukuStateMachine.postRunningLatchForTesting = latch
        ShizukuStateMachine.set(State.RUNNING)
        val deadline = System.currentTimeMillis() + 30_000
        while (latch.count != 0L) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for the post-RUNNING work" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun reported() = ShizukuIssues.top()?.takeIf { it.key == ShizukuIssues.KEY_USB_MODE }

    @Test
    fun readsTheModeFromTheReport() {
        assertEquals("MIDI", UsbModeGuard.parse(dump("MIDI")))
        assertEquals("MTP", UsbModeGuard.parse(dump("[\n        MTP\n        PTP\n      ]")))
        assertEquals(UsbModeGuard.NONE, UsbModeGuard.parse(dump(null)))
        // Unreadable is not the same as unset.
        assertNull(UsbModeGuard.parse(null))
        assertNull(UsbModeGuard.parse("Permission Denial: can't dump UsbManager"))
    }

    @Test
    fun aModeAndroidPrintsAsANumberIsStillAMode() {
        assertEquals("NCM", UsbModeGuard.parse(dump("0x400")))
        assertEquals("0X800", UsbModeGuard.parse(dump("0x800")))
        assertEquals(UsbModeGuard.NONE, UsbModeGuard.parse(dump("0x0")))
    }

    @Test
    fun saysNothingUntilTheServiceHasDropped() {
        phoneMode = "MIDI"
        serverStarted()
        assertNull(reported())
    }

    @Test
    fun reportsTheModeAfterADropAndClearsItOnceFixed() {
        phoneMode = "MIDI"
        DeactivationAdvisor.recordUnexpectedDrop()
        serverStarted()
        assertTrue(reported()!!.text.contains("MIDI"))
        assertEquals(ShizukuIssues.Severity.PROBLEM, reported()!!.severity)

        assertTrue(runBlocking { UsbModeGuard.fix(app) })
        assertNull(phoneMode)
        assertNull(reported())
    }

    private fun assertNotBlamed() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        serverStarted()
        assertNull(reported())
        val checks = runBlocking { ServiceDoctor.runFullDiagnostics(app) }.checks
        assertTrue(checks.none { it.id == UsbModeGuard.ID })
    }

    @Test
    fun adbdThatSurvivedTheDropClearsTheMode() {
        adbdAge = 4 * 3600 + 16 * 60 + 39
        assertNotBlamed()
    }

    @Test
    fun aDropAwayFromAnyLockIsNotBlamedOnTheMode() {
        lockAge = 600
        assertNotBlamed()
    }

    @Test
    fun readsEveryAgeFormat() {
        val now = 1_800_000_000_000L
        val lock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now - 120_000)

        fun proves(age: String) =
            UsbModeGuard.provesSwitch("$age adbd\ntime=\"$lock\" type=KEYGUARD_HIDDEN", listOf(now - 120_000), now)
        assertTrue(proves("      02:00"))
        assertFalse(proves("      02:30"))
        assertFalse(proves("   01:02:00"))
        assertFalse(proves(" 1-00:02:00"))
        assertFalse(UsbModeGuard.provesSwitch("", listOf(now), now))
    }

    @Test
    fun aChargingOnlyPhoneIsNeverBlamed() {
        DeactivationAdvisor.recordUnexpectedDrop()
        serverStarted()
        assertNull(reported())
        assertNull(UsbModeGuard.conflict())
    }

    @Test
    fun rootStartsAreNotAffected() {
        phoneMode = "MTP"
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ROOT)
        assertNull(UsbModeGuard.conflict())
    }

    @Test
    fun keepingTheModeStopsTheReports() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        serverStarted()
        assertNotNull(reported())
        UsbModeGuard.keep(app)
        assertNull(reported())
        UsbModeGuard.check(app)
        assertNull(reported())
    }

    @Test
    fun homeShowsTheNoticeOnlyOnce() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        UsbModeGuard.check(app)
        UsbModeGuard.check(app)
        assertNotNull("not seen yet, so it stays", reported())

        reported()!!.onShownOnHome!!()
        UsbModeGuard.check(app)
        assertNull(reported())
        assertEquals("Service Doctor still knows", "MTP", UsbModeGuard.conflict())

        phoneMode = "MIDI"
        UsbModeGuard.check(app)
        assertNotNull("another mode is news", reported())
    }

    @Test
    fun theDropOurOwnFixCausesIsNotACrash() {
        phoneMode = "MTP"
        val before = System.currentTimeMillis()
        assertTrue(runBlocking { UsbModeGuard.fix(app) })
        assertTrue(UsbModeGuard.explainsDrop(before + 1_000, 0, 0))
        assertFalse("a crash a minute earlier is one", UsbModeGuard.explainsDrop(before - 60_000, 0, 0))
        assertFalse("a crash a minute later is one", UsbModeGuard.explainsDrop(before + 60_000, 0, 0))
    }

    @Test
    fun aFixAndroidRefusedExcusesNothing() {
        phoneMode = "MTP"
        val shell = DeviceOptimizer.runCommandOutputForTesting!!
        DeviceOptimizer.runCommandOutputForTesting = { cmd -> if (cmd.startsWith("svc usb")) null else shell(cmd) }
        val before = System.currentTimeMillis()
        assertFalse(runBlocking { UsbModeGuard.fix(app) })
        assertFalse("nothing was switched", UsbModeGuard.explainsDrop(before + 1_000, 0, 0))
    }

    @Test
    fun onlyADropAtAUsbSwitchIsExcused() {
        val at = 1_000_000L
        assertTrue("Android announced the switch", UsbModeGuard.explainsDrop(at, usbSwitchAt = at - 200, screenChangeAt = 0))
        assertTrue("the broadcast can come after the drop", UsbModeGuard.explainsDrop(at, at + 500, 0))
        assertFalse("a real crash later on", UsbModeGuard.explainsDrop(at + 60_000, at, at))

        assertFalse("a lock alone proves nothing", UsbModeGuard.explainsDrop(at, 0, at))
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        assertEquals("MTP", UsbModeGuard.conflict())
        assertTrue("unless this mode is known to do it", UsbModeGuard.explainsDrop(at, 0, at))

        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ROOT)
        assertFalse(UsbModeGuard.explainsDrop(at, at, at))
    }

    @Test
    fun serviceDoctorOffersAutomaticRestartOnlyAfterADropWithItOff() {
        fun row() = runBlocking { ServiceDoctor.runFullDiagnostics(app) }.checks.find { it.id == "auto_restart" }
        assertNull("never dropped", row())
        DeactivationAdvisor.recordUnexpectedDrop()
        assertFalse("must never turn it on by itself", row()!!.autoHeal)
        assertNotNull(KnowledgebaseRegistry.guideForCheck("auto_restart"))

        val offer = row()!!
        // Robolectric only records the service start, as if Android had refused it.
        assertFalse("not fixed while nothing watches", runBlocking { offer.autoFix!!(app) })
        assertNotNull("still there to try again", row())
        assertFalse("the switch is off again", ShizukuSettings.getWatchdog())
        val watchdog = Robolectric.buildService(WatchdogService::class.java).create()
        try {
            assertTrue(runBlocking { offer.autoFix!!(app) })
        } finally {
            watchdog.destroy()
        }
        assertTrue(ShizukuSettings.getWatchdog() && ShizukuSettings.isWatchdogAutoRestartEnabled())
        assertNull(row())
    }

    @Test
    fun dontShowAgainKeepsTheMode() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        UsbModeGuard.check(app)
        reported()!!.onDontShowAgain!!()
        assertNull(reported())
        assertTrue(UsbModeGuard.isKept())
    }

    @Test
    fun withTheWatchdogOnItIsNotCountedAsAProblem() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        assertNull(UsbModeGuard.knownConflict())
        UsbModeGuard.check(app)
        val withoutWatchdog = reported()!!.text
        assertEquals("MTP", UsbModeGuard.knownConflict())

        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG, true)
            .commit()
        UsbModeGuard.check(app)
        assertFalse(reported()!!.text == withoutWatchdog)

        fun row() = runBlocking { ServiceDoctor.runFullDiagnostics(app) }.checks.single { it.id == UsbModeGuard.ID }
        assertTrue(row().optional)

        ShizukuSettings
            .getPreferences()
            .edit()
            .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, false)
            .commit()
        assertFalse(row().optional)
    }

    @Test
    fun serviceDoctorListsItEvenWhileTheServiceIsDown() {
        phoneMode = "MTP"
        DeactivationAdvisor.recordUnexpectedDrop()
        assertEquals("MTP", UsbModeGuard.conflict())
        shellAnswers = false

        fun row() = runBlocking { ServiceDoctor.runFullDiagnostics(app) }.checks.single { it.id == UsbModeGuard.ID }
        assertFalse(row().ok)
        assertFalse(row().optional)
        assertFalse("must never change the mode by itself", row().autoHeal)
        assertNotNull(KnowledgebaseRegistry.guideForCheck(UsbModeGuard.ID))

        UsbModeGuard.keep(app)
        assertTrue(row().optional)
    }
}
