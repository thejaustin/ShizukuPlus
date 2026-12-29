package af.shizuku.manager.utils

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import android.content.Context
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

/**
 * Developer options → "Default USB configuration" is the mode Android switches USB to while the
 * phone is unlocked. With anything but "No data transfer", locking switches it back to charging and
 * unlocking switches it on again, even with no cable attached. Each switch restarts adbd, and a
 * service started over ADB dies with it, so Shizuku+ stops whenever the screen locks.
 *
 * Only a privileged shell can read the setting, so it is read at every start and remembered: when
 * the service is down, Service Doctor can still say why.
 */
object UsbModeGuard {
    /** The check's id in Service Doctor, its help, and the "Keep it" choice. */
    const val ID = "usb_mode"
    const val NONE = "NONE"

    /** This device's setting when it was last read. Not part of settings backups. */
    const val KEY_LAST_MODE = "usb_default_mode_seen"

    private const val READ = "dumpsys usb"
    private const val CLEAR = "svc usb setScreenUnlockedFunctions"

    // The dump lists the functions only when there are any, as KEY=MIDI or, for several, KEY=[ MTP ...
    private val FUNCTIONS = Regex("""screen_unlocked_functions=\s*(?:\[\s*)?([A-Za-z_]+)""")
    private const val DUMP_MARKER = "device_manager="

    /** The default USB function in a `dumpsys usb` report, [NONE] when unset, null when it isn't such a report. */
    fun parse(dump: String?): String? {
        if (dump == null || DUMP_MARKER !in dump) return null
        return FUNCTIONS
            .find(dump)
            ?.groupValues
            ?.get(1)
            ?.uppercase() ?: NONE
    }

    /** Reads the setting now and remembers it. Null without a privileged shell. Call off the main thread. */
    fun read(): String? =
        parse(DeviceOptimizer.runCommandOutput(READ))?.also {
            ShizukuSettings
                .getPreferences()
                ?.edit()
                ?.putString(KEY_LAST_MODE, it)
                ?.apply()
        }

    private fun lastRead(): String? = ShizukuSettings.getPreferences()?.getString(KEY_LAST_MODE, null)

    /** The mode that conflicts with a service started over ADB, or null when nothing does. */
    fun conflict(): String? {
        // A root-started service isn't adbd's child, so it survives the switch.
        if (ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ROOT) return null
        return (read() ?: lastRead())?.takeIf { it != NONE }
    }

    /** The user wants this USB mode; Service Doctor keeps showing it, without counting it as a problem. */
    fun isKept(): Boolean = AdaptiveRecommendationManager.isDismissedById(ID)

    @Synchronized
    fun keep(context: Context) {
        AdaptiveRecommendationManager.setDismissed(ID)
        ShizukuIssues.clear(context, ShizukuIssues.KEY_USB_MODE)
    }

    /**
     * At every start: tell the user when this setting is on and the service has dropped lately. On
     * its own the setting is only listed in Service Doctor, as it may never have caused a stop.
     */
    fun check(context: Context) {
        publish(context, conflict())
    }

    /** Locked with [keep], so a check already under way can't bring back a warning the user just dismissed. */
    @Synchronized
    private fun publish(
        context: Context,
        mode: String?,
    ) {
        if (mode == null || isKept() || DeactivationAdvisor.getRecentDropCount() == 0) {
            ShizukuIssues.clear(context, ShizukuIssues.KEY_USB_MODE)
            return
        }
        val doctor = ShizukuIssues.openDoctorAction(context)
        ShizukuIssues.report(
            context,
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_USB_MODE,
                ShizukuIssues.Severity.PROBLEM,
                context.getString(R.string.issue_usb_mode_title),
                context.getString(R.string.issue_usb_mode_text, label(context, mode)),
                listOf(doctor),
                doctor.intent,
            ),
        )
    }

    /**
     * Sets the default to "No data transfer". That is itself a USB switch, so the service usually
     * dies before it can answer: wait for it to return and read the setting back.
     */
    suspend fun fix(context: Context): Boolean {
        DeviceOptimizer.runCommandOutput(CLEAR)
        delay(SETTLE_MS)
        if (!awaitService(RETURN_MS)) {
            // Watchdog restarts it by itself; starting it here too could make two.
            if (!af.shizuku.manager.service.WatchdogService
                    .isRestarting()
            ) {
                ShizukuReceiverStarter.start(context, forceStart = true)
            }
            awaitService(RETURN_MS)
        }
        val fixed = read() == NONE
        if (fixed) ShizukuIssues.clear(context, ShizukuIssues.KEY_USB_MODE)
        return fixed
    }

    private suspend fun awaitService(timeoutMs: Long): Boolean {
        if (DeviceOptimizer.runCommandOutputForTesting != null) return true
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (Shizuku.pingBinder()) return true
            delay(500)
        }
        return false
    }

    /** The mode as Android's own settings name it. */
    fun label(
        context: Context,
        mode: String,
    ): String =
        when (mode) {
            "MTP" -> context.getString(R.string.usb_mode_mtp)
            "PTP" -> context.getString(R.string.usb_mode_ptp)
            "RNDIS", "NCM" -> context.getString(R.string.usb_mode_tethering)
            else -> mode
        }

    private const val SETTLE_MS = 1500L
    private const val RETURN_MS = 15_000L
}
