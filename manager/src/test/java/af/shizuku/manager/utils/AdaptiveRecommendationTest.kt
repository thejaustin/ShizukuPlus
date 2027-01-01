package af.shizuku.manager.utils

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.settings.ServiceDoctorActivity
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.appcompat.app.AlertDialog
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Each suggestion shows when its situation is there, and stays away when it isn't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AdaptiveRecommendationTest {
    private lateinit var app: Application
    private lateinit var screen: ActivityController<out Activity>
    private val context: Context get() = screen.get()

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
        AdaptiveRecommendationManager.resetAll()
        screen = Robolectric.buildActivity(ServiceDoctorActivity::class.java).setup()
    }

    @After
    fun tearDown() {
        screen.pause().stop().destroy()
        ShizukuStateMachine.resetForTesting()
    }

    private fun batterySaver(on: Boolean) = shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)

    private fun set(
        key: String,
        value: Boolean,
    ) = ShizukuSettings
        .getPreferences()
        .edit()
        .putBoolean(key, value)
        .commit()

    @Test
    fun batterySaverIsMentionedOnlyWhenItCanStopARestart() {
        batterySaver(true)
        set(ShizukuSettings.Keys.KEY_WATCHDOG, false)
        set(ShizukuSettings.Keys.KEY_START_ON_BOOT, false)
        assertFalse("nothing restarts the service", AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        set(ShizukuSettings.Keys.KEY_WATCHDOG, true)
        batterySaver(false)
        assertFalse("Battery Saver is off", AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        batterySaver(true)
        assertTrue(AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        val button = (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
        assertEquals(app.getString(R.string.recommendation_battery_saver_open), button.text.toString())
    }

    @Test
    fun aSuggestionComesOnceUntilItIsReset() {
        batterySaver(true)
        set(ShizukuSettings.Keys.KEY_WATCHDOG, true)
        assertTrue(AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        assertFalse(AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        AdaptiveRecommendationManager.resetAll()
        assertTrue("reset brings it back", AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
    }

    @Test
    fun nothingShowsWhenDismissedOrSwitchedOff() {
        batterySaver(true)
        set(ShizukuSettings.Keys.KEY_WATCHDOG, true)
        AdaptiveRecommendationManager.setDismissed(AdaptiveRecommendationManager.ID_BATTERY_SAVER)
        assertFalse(AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
        AdaptiveRecommendationManager.resetAll()
        ShizukuSettings.setAdaptiveRecommendationsEnabled(false)
        assertFalse(AdaptiveRecommendationManager.maybeRecommendBatterySaver(context))
    }

    @Test
    fun tcpModeIsSuggestedOnlyWithoutRootAndWhileOff() {
        ShizukuSettings.setTcpMode(true)
        assertFalse(AdaptiveRecommendationManager.maybeRecommendTcpMode(context))
        assertFalse(AdaptiveRecommendationManager.maybeRecommendUsbTcpMode(context))
        ShizukuSettings.setTcpMode(false)
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ROOT)
        assertFalse(AdaptiveRecommendationManager.maybeRecommendTcpMode(context))
        assertFalse(AdaptiveRecommendationManager.maybeRecommendUsbTcpMode(context))
        ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
        assertTrue(AdaptiveRecommendationManager.maybeRecommendTcpMode(context))
        assertTrue(AdaptiveRecommendationManager.maybeRecommendUsbTcpMode(context))
    }

    @Test
    fun theNetworkGuardTurnsOnWhenAccepted() {
        assertTrue(AdaptiveRecommendationManager.maybeRecommendTcpNetworkGuard(context))
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(NetworkTrust.MODE_OPEN, NetworkTrust.mode())
        AdaptiveRecommendationManager.resetAll()
        assertFalse("already protected", AdaptiveRecommendationManager.maybeRecommendTcpNetworkGuard(context))
    }
}
