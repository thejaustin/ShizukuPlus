package af.shizuku.manager.harness

import af.shizuku.manager.adb.AdbServerPin
import android.app.Application
import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AdbServerPinSettingTest {
    private lateinit var world: FakeWorld
    private val app get() = RuntimeEnvironment.getApplication()
    private val wifi = "adb_wifi_enabled"

    @Before fun setup() {
        world = FakeWorld(app).also { it.install() }
    }

    @After fun cleanup() = world.close()

    private fun recordPin() {
        val pins = AdbServerPin.store()
        pins.commit("recorded-pin", pins.snapshot())
        assertEquals("recorded-pin", pins.connectPin)
    }

    private fun set(
        name: String,
        value: Int,
    ) = Settings.Global.putInt(app.contentResolver, name, value)

    private fun toggleWirelessDebugging(sdkInt: Int) {
        set(wifi, 1)
        AdbServerPin.putSetting(app, wifi, 0, sdkInt = sdkInt)
        AdbServerPin.putSetting(app, wifi, 1, sdkInt = sdkInt)
    }

    @Test fun android17WirelessToggleKeepsPinWhenUsbDebuggingReadsZero() {
        set(Settings.Global.ADB_ENABLED, 0)
        recordPin()
        toggleWirelessDebugging(sdkInt = 37)
        assertEquals("recorded-pin", AdbServerPin.store().connectPin)
    }

    @Test fun olderAndroidWirelessToggleClearsPinWhenUsbDebuggingIsOff() {
        set(Settings.Global.ADB_ENABLED, 0)
        recordPin()
        toggleWirelessDebugging(sdkInt = 35)
        assertNull(AdbServerPin.store().connectPin)
    }

    @Test fun wirelessToggleKeepsPinWhenUsbDebuggingIsOn() {
        set(Settings.Global.ADB_ENABLED, 1)
        recordPin()
        toggleWirelessDebugging(sdkInt = 35)
        assertNotNull(AdbServerPin.store().connectPin)
    }

    @Test fun android17UsbDebuggingChangeStillClearsPin() {
        set(Settings.Global.ADB_ENABLED, 1)
        recordPin()
        AdbServerPin.putSetting(app, Settings.Global.ADB_ENABLED, 0, sdkInt = 37)
        assertNull(AdbServerPin.store().connectPin)
    }
}
