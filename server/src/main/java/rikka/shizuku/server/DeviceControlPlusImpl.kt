package rikka.shizuku.server

import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.common.util.UserHandleCompat
import af.shizuku.server.IDeviceControlPlus
import rikka.shizuku.server.util.ShellExecutor

/**
 * Implements IDeviceControlPlus using shell commands and Binder IPC available to uid 2000.
 *
 * Shell has WRITE_SETTINGS and WRITE_SECURE_SETTINGS as install-time grants, and is
 * authorised to call svc/media/reboot utilities without additional permissions.
 */
/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class DeviceControlPlusImpl(private val allowed: java.util.function.BooleanSupplier) : IDeviceControlPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "DeviceControlPlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "DeviceControlPlus"
        private val VALID_NAMESPACES = setOf("system", "secure", "global")
        private val VALID_USB_FUNCTIONS = setOf("mtp", "ptp", "charging", "none", "rndis", "midi", "ncm")
        // "edl" (Emergency Download) is deliberately excluded: it drops the device into a
        // vendor flash mode that most users can't exit without a PC + firmware, so exposing
        // it across an untrusted Binder boundary is a bricking foot-gun.
        private val VALID_REBOOT_REASONS = setOf(null, "recovery", "bootloader", "fastboot", "quiescent")
        private val VALID_STREAMS = 0..5
        private val NIGHT_MODES = setOf("yes", "no", "auto")
        private val DND_MODES = setOf("none", "priority", "alarms", "off")
        private val SETTING_KEY = Regex("[A-Za-z0-9_.:-]{1,128}")

        // Android's rescue feature steps in after a few System UI crashes in a short time.
        private const val SYSTEM_UI_RESTART_GAP_MS = 3 * 60 * 1000L
    }

    /** Global settings have no user. The others belong to the caller's: without --user, the owner's change. */
    private fun settingsCommand(namespace: String, verb: String, vararg args: String): Array<String> {
        val user = if (namespace == "global") emptyList() else listOf("--user", callingUserId().toString())
        return (listOf("settings") + user + verb + namespace + args).toTypedArray()
    }

    private fun settingsPut(namespace: String, key: String, value: String): Boolean {
        if (namespace !in VALID_NAMESPACES) return false
        if (BootCriticalSettings.refuse(TAG, namespace, key, value)) return false
        return ShellExecutor.execBool(*settingsCommand(namespace, "put", key, value))
    }

    // ── Connectivity ──────────────────────────────────────────────────────────

    override fun setAirplaneModeEnabled(enabled: Boolean): Boolean {
        // The command also tells the radios; shell may not send that broadcast since Android 7.
        if (Build.VERSION.SDK_INT >= 30 &&
            ShellExecutor.execBool("cmd", "connectivity", "airplane-mode", if (enabled) "enable" else "disable")
        ) {
            return true
        }
        val value = if (enabled) "1" else "0"
        val ok = settingsPut("global", "airplane_mode_on", value)
        if (ok) {
            // Broadcast so telephony/WiFi radios react immediately
            val state = if (enabled) "true" else "false"
            ShellExecutor.exec("am", "broadcast", "-a", "android.intent.action.AIRPLANE_MODE", "--ez", "state", state)
        }
        return ok
    }

    override fun setWifiEnabled(enabled: Boolean): Boolean =
        ShellExecutor.execKnown("svc", "wifi", if (enabled) "enable" else "disable")

    override fun setBluetoothEnabled(enabled: Boolean): Boolean =
        ShellExecutor.execKnown("svc", "bluetooth", if (enabled) "enable" else "disable")

    override fun setMobileDataEnabled(enabled: Boolean): Boolean =
        ShellExecutor.execKnown("svc", "data", if (enabled) "enable" else "disable")

    override fun setNfcEnabled(enabled: Boolean): Boolean =
        ShellExecutor.execKnown("svc", "nfc", if (enabled) "enable" else "disable")

    // ── USB ───────────────────────────────────────────────────────────────────

    override fun setUsbFunction(function: String?): Boolean {
        if (function == null || function !in VALID_USB_FUNCTIONS) return false
        // Charging only is the empty function; adb is a developer option, not a USB function.
        val args = if (function == "charging" || function == "none") emptyArray() else arrayOf(function)
        return ShellExecutor.execKnown("svc", "usb", if (Build.VERSION.SDK_INT < 28) "setFunction" else "setFunctions", *args)
    }

    // ── Power ─────────────────────────────────────────────────────────────────

    override fun reboot(reason: String?): Boolean {
        if (reason != null && reason !in VALID_REBOOT_REASONS) return false
        return if (reason.isNullOrEmpty()) {
            ShellExecutor.execBool("reboot")
        } else {
            ShellExecutor.execBool("reboot", reason)
        }
    }

    override fun shutdown(): Boolean =
        ShellExecutor.execBool("svc", "power", "shutdown")

    // ── Display ───────────────────────────────────────────────────────────────

    override fun setScreenBrightness(level: Int): Boolean {
        val clamped = level.coerceIn(0, 255)
        // Disable auto-brightness first so the manual level takes effect
        settingsPut("system", "screen_brightness_mode", "0")
        return settingsPut("system", "screen_brightness", clamped.toString())
    }

    override fun setAutoBrightnessEnabled(enabled: Boolean): Boolean =
        settingsPut("system", "screen_brightness_mode", if (enabled) "1" else "0")

    override fun setScreenTimeout(ms: Int): Boolean =
        when {
            // Android turns anything this low into its shortest timeout, not "never".
            ms == -1 -> settingsPut("system", "screen_off_timeout", Int.MAX_VALUE.toString())
            ms <= 0 -> false
            else -> settingsPut("system", "screen_off_timeout", ms.toString())
        }

    override fun setAutoRotateEnabled(enabled: Boolean): Boolean =
        settingsPut("system", "accelerometer_rotation", if (enabled) "1" else "0")

    // ── Audio ─────────────────────────────────────────────────────────────────

    override fun setStreamVolume(stream: Int, level: Int): Boolean {
        if (stream !in VALID_STREAMS) return false
        // Try AudioManager binder first (works even when media command not available)
        try {
            val binder = ServiceManager.getService("audio") ?: error("no audio service")
            val stub = Class.forName("android.media.IAudioService\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .invoke(null, binder) ?: error("asInterface null")
            // setStreamVolume(int streamType, int index, int flags, String callingPackage)
            stub.javaClass.getMethod("setStreamVolume", Int::class.java, Int::class.java, Int::class.java, String::class.java)
                .invoke(stub, stream, level, 0, "com.android.shell")
            return true
        } catch (e: Exception) {
            Log.d(TAG, "setStreamVolume binder failed, trying media command", e)
        }
        // Fallback: media volume command (Android 11+)
        return ShellExecutor.execBool("cmd", "media_session", "volume", "--stream", stream.toString(), "--set", level.toString())
    }

    override fun getStreamVolume(stream: Int): Int {
        if (stream !in VALID_STREAMS) return -1
        try {
            val binder = ServiceManager.getService("audio") ?: error("no audio")
            val stub = Class.forName("android.media.IAudioService\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?: error("null stub")
            return stub.javaClass.getMethod("getStreamVolume", Int::class.java)
                .invoke(stub, stream) as? Int ?: -1
        } catch (e: Exception) {
            Log.d(TAG, "getStreamVolume binder failed, trying media command", e)
        }
        val out = ShellExecutor.exec("cmd", "media_session", "volume", "--stream", stream.toString(), "--get")
        // Output: "volume is X" or "Current volume: X"
        return Regex("""volume is (\d+)""").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    // ── System Appearance ─────────────────────────────────────────────────────

    override fun setFontScale(scale: Float): Boolean {
        if (!scale.isFinite()) return false
        val clamped = scale.coerceIn(0.70f, 2.00f)
        return settingsPut("system", "font_scale", "%.2f".format(java.util.Locale.ROOT, clamped))
    }

    override fun setAnimationsEnabled(enabled: Boolean): Boolean {
        val v = if (enabled) "1.0" else "0.0"
        val a = settingsPut("global", "window_animation_scale", v)
        val b = settingsPut("global", "transition_animation_scale", v)
        val c = settingsPut("global", "animator_duration_scale", v)
        return a && b && c
    }

    // ── Settings convenience ──────────────────────────────────────────────────

    override fun putSetting(namespace: String?, key: String?, value: String?): Boolean {
        if (namespace == null || key == null || value == null) return false
        if (namespace !in VALID_NAMESPACES) return false
        return settingsPut(namespace, key, value)
    }

    override fun getSetting(namespace: String?, key: String?): String? {
        if (namespace == null || key == null) return null
        if (namespace !in VALID_NAMESPACES) return null
        val out = ShellExecutor.exec(*settingsCommand(namespace, "get", key))
        return if (out == "null" || out.isEmpty()) null else out
    }

    override fun deleteSetting(namespace: String?, key: String?): Boolean {
        if (namespace !in VALID_NAMESPACES || key == null || !SETTING_KEY.matches(key)) return false
        if (BootCriticalSettings.refuse(TAG, namespace!!, key, null)) return false
        return ShellExecutor.execBool(*settingsCommand(namespace, "delete", key))
    }

    // ── Quick toggles ─────────────────────────────────────────────────────────

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    override fun setLocationEnabled(enabled: Boolean): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            ShellExecutor.execBool("cmd", "location", "set-location-enabled", enabled.toString(), "--user", callingUserId().toString())
        } else {
            settingsPut("secure", "location_mode", if (enabled) "3" else "0")
        }

    override fun setNightMode(mode: String?): Boolean = mode in NIGHT_MODES && ShellExecutor.execBool("cmd", "uimode", "night", mode!!)

    override fun setDoNotDisturb(mode: String?): Boolean = mode in DND_MODES && ShellExecutor.execBool("cmd", "notification", "set_dnd", mode!!)

    override fun setBatterySaverEnabled(enabled: Boolean): Boolean {
        val value = if (enabled) "1" else "0"
        ShellExecutor.exec("cmd", "power", "set-mode", value)
        // The command says nothing when Android refuses, as it does on a charger.
        return ShellExecutor.exec("settings", "get", "global", "low_power").let { it == value || (!enabled && it == "null") }
    }

    override fun setExtraDim(enabled: Boolean, level: Int): Boolean {
        if (Build.VERSION.SDK_INT < 31 || level !in -1..100) return false
        if (level >= 0 && !settingsPut("secure", "reduce_bright_colors_level", level.toString())) return false
        return settingsPut("secure", "reduce_bright_colors_activated", if (enabled) "1" else "0")
    }

    override fun setAlwaysOnDisplayEnabled(enabled: Boolean): Boolean {
        val value = if (enabled) "1" else "0"
        // One UI goes by its own switch and only mirrors it to the standard one.
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true) && !settingsPut("system", "aod_mode", value)) return false
        return settingsPut("secure", "doze_always_on", value)
    }

    override fun lockScreen(): Boolean {
        try {
            val wm = Class.forName("android.view.IWindowManager\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .invoke(null, ServiceManager.getService("window")) ?: error("no window service")
            wm.javaClass.getMethod("lockNow", android.os.Bundle::class.java).invoke(wm, null as android.os.Bundle?)
        } catch (e: Exception) {
            Log.w(TAG, "lockNow failed; the screen still turns off", e)
        }
        return ShellExecutor.execBool("input", "keyevent", "223") // KEYCODE_SLEEP
    }

    override fun wakeScreen(): Boolean = ShellExecutor.execBool("input", "keyevent", "224") // KEYCODE_WAKEUP

    private var lastSystemUiRestart = 0L

    @Synchronized
    override fun restartSystemUi(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastSystemUiRestart != 0L && now - lastSystemUiRestart < SYSTEM_UI_RESTART_GAP_MS) return false
        lastSystemUiRestart = now
        return ShellExecutor.execBool("am", "crash", "com.android.systemui")
    }
}
