package af.shizuku.manager.fleet

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.ProvisionAuthReceiver
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FleetAccessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("fleet-test", Context.MODE_PRIVATE)

    @Before
    fun setup() {
        ShizukuSettings.setPreferencesForTesting(prefs)
        FleetAccess.setEnabled(context, false)
    }

    @After
    fun cleanup() {
        FleetAccess.setEnabled(context, false)
        ShizukuSettings.setPreferencesForTesting(null)
    }

    @Test
    fun unavailablePrivateStorageDeniesReadsAndWrites() {
        val unavailable =
            object : ContextWrapper(context) {
                override fun createDeviceProtectedStorageContext(): Context = throw IllegalStateException("storage unavailable")
            }
        assertFalse(FleetAccess.isEnabled(unavailable))
        assertFalse(FleetAccess.setEnabled(unavailable, true))
    }

    @Test
    fun profileRequiresLocalConsentEvenWhenPreferencesWereRestored() {
        val profile = """{"tcp_port":4444}"""
        prefs.edit().putBoolean("fleet_access", true).commit()
        assertFalse(FleetProfileApplier.applyJson(context, profile).success)
        assertFalse(prefs.contains("tcp_port"))
        assertTrue(FleetAccess.setEnabled(context, true))
        assertTrue(FleetProfileApplier.applyJson(context, profile).success)
        assertEquals("4444", prefs.getString("tcp_port", null))
        assertTrue(FleetAccess.setEnabled(context, false))
        assertFalse(FleetProfileApplier.applyJson(context, profile).success)
    }

    @Test
    fun disabledProvisioningCannotReplaceTheAutomationToken() {
        val token = "local-test-token-of-the-required-length"
        val request = Intent("${context.packageName}.PROVISION_AUTH").putExtra("auth_token", token)
        ProvisionAuthReceiver().onReceive(context, request)
        assertFalse(prefs.contains("auth_token"))
    }

    @Test
    fun malformedProfileCannotPartiallyApplyOrReset() {
        assertTrue(FleetAccess.setEnabled(context, true))
        prefs.edit().putString("tcp_port", "9876").commit()
        val invalid = """{"_meta":{"clear_existing":true},"tcp_port":1234,"watchdog":42}"""
        assertFalse(FleetProfileApplier.applyJson(context, invalid).success)
        assertEquals("9876", prefs.getString("tcp_port", null))
    }
}
