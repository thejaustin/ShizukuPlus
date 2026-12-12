package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.worker.AdbStartWorker
import android.content.ContentResolver
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify

class WirelessAdbUserStopTest :
    FunSpec({
        lateinit var context: Context
        lateinit var resolver: ContentResolver
        var nowMs = 10_000L

        beforeTest {
            nowMs = 10_000L
            resolver = mockk(relaxed = true)
            context =
                mockk<Context>(relaxed = true).also {
                    every { it.applicationContext } returns it
                    every { it.contentResolver } returns resolver
                    every { it.packageName } returns "af.shizuku.plus.api"
                }

            mockkStatic(SystemClock::class)
            every { SystemClock.elapsedRealtime() } answers { nowMs }

            mockkStatic(ShizukuSettings::class)
            every { ShizukuSettings.isStopOnWirelessAdbOffEnabled() } returns true
            every { ShizukuSettings.getLastLaunchMode() } returns ShizukuSettings.LaunchMethod.ADB
            every { ShizukuSettings.getLastSettledState() } returns "RUNNING"

            mockkObject(UserStopFlag)
            every { UserStopFlag.isSet() } returns false
            every { UserStopFlag.mark() } just runs

            mockkStatic(NetworkStateHelper::class)
            every { NetworkStateHelper.isWifiConnected(any()) } returns true
            every { NetworkStateHelper.isHotspotEnabled(any()) } returns false

            ReconnectTrigger.resetWifiObserverForTesting(initialEnabled = true)
            ReconnectTrigger.stateProviderForTesting = { ShizukuStateMachine.State.RUNNING }

            mockkObject(AdbStartWorker.Companion)
            every { AdbStartWorker.cancel(any()) } just runs

            mockkObject(ActivityLogManager)
            every { ActivityLogManager.log(any(), any(), any()) } just runs

            SettingsHelper.resetInternalWifiOffForTesting()
        }

        afterTest {
            SettingsHelper.resetInternalWifiOffForTesting()
            ReconnectTrigger.resetWifiObserverForTesting(null)
            unmockkAll()
        }

        test("marks user stop when wireless debugging switches 1 -> 0 on Wi-Fi") {
            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe true

            verify(exactly = 1) { UserStopFlag.mark() }
            verify(exactly = 1) { AdbStartWorker.cancel(context) }
        }

        test("ignores 0 -> 0 and 0 -> 1 transitions") {
            ReconnectTrigger.resetWifiObserverForTesting(initialEnabled = false)

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false
            ReconnectTrigger.onWifiAdbSettingChanged(context, true) shouldBe false

            verify(exactly = 0) { UserStopFlag.mark() }
        }

        test("does not mark user stop when Wi-Fi and hotspot are both off") {
            every { NetworkStateHelper.isWifiConnected(any()) } returns false
            every { NetworkStateHelper.isHotspotEnabled(any()) } returns false

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false

            verify(exactly = 0) { UserStopFlag.mark() }
        }

        test("does not mark user stop after Shizuku+ itself turned adb_wifi_enabled off") {
            mockkStatic(Settings.Global::class)
            every { Settings.Global.putLong(resolver, "adb_wifi_enabled", 0L) } returns true

            SettingsHelper.putGlobalSafely(context, "adb_wifi_enabled", 0L) shouldBe true
            SettingsHelper.wasRecentInternalWifiOff() shouldBe true

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false
            verify(exactly = 0) { UserStopFlag.mark() }

            nowMs += 6_000L
            SettingsHelper.wasRecentInternalWifiOff() shouldBe false
        }

        test("does not mark user stop while a start is already in STARTING") {
            ReconnectTrigger.stateProviderForTesting = { ShizukuStateMachine.State.STARTING }

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false

            verify(exactly = 0) { UserStopFlag.mark() }
        }

        test("respects the behavior toggle when disabled") {
            every { ShizukuSettings.isStopOnWirelessAdbOffEnabled() } returns false

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false

            verify(exactly = 0) { UserStopFlag.mark() }
        }

        test("ignores wireless debugging changes in root launch mode") {
            every { ShizukuSettings.getLastLaunchMode() } returns ShizukuSettings.LaunchMethod.ROOT

            ReconnectTrigger.onWifiAdbSettingChanged(context, false) shouldBe false

            verify(exactly = 0) { UserStopFlag.mark() }
        }
    })
