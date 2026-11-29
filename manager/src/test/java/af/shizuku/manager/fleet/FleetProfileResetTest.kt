package af.shizuku.manager.fleet

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.BootCompleteReceiver
import android.app.AlarmManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FleetProfileResetTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After
    fun cleanup() {
        FleetAccess.setEnabled(context, false)
        ShizukuSettings.setPreferencesForTesting(null)
    }

    @Test
    fun resetValidatesBeforeRestoringBootReceiverAndCancellingWatchdogAlarm() {
        val prefs = context.getSharedPreferences("profile-reset", Context.MODE_PRIVATE)
        ShizukuSettings.setPreferencesForTesting(prefs)
        assertTrue(FleetAccess.setEnabled(context, true))
        val component = ComponentName(context, BootCompleteReceiver::class.java)
        context.packageManager.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        prefs.edit().putBoolean("start_on_boot", false).commit()
        ShizukuSettings.setWatchdog(context, true)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        assertNotNull(alarms.peekNextScheduledAlarm())

        val invalid = """{"_meta":{"clear_existing":true},"tcp_port":-1}"""
        assertFalse(FleetProfileApplier.applyJson(context, invalid).success)
        assertFalse(ShizukuSettings.getStartOnBoot(context))
        assertTrue(ShizukuSettings.getWatchdog())
        assertNotNull(alarms.peekNextScheduledAlarm())

        val profile = """{"_meta":{"clear_existing":true},"tcp_port":4321}"""
        val result = FleetProfileApplier.applyJson(context, profile)
        assertTrue(result.message, result.success)
        assertEquals(1, result.appliedCount)
        assertTrue(ShizukuSettings.getStartOnBoot(context))
        assertTrue(prefs.getBoolean("start_on_boot", false))
        assertFalse(ShizukuSettings.getWatchdog())
        assertNull(alarms.peekNextScheduledAlarm())
    }
}
