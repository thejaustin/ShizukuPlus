package af.shizuku.manager.utils

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import android.content.Context
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Developer options → "Default USB configuration" is the mode Android switches USB to while the
 * phone is unlocked. On some phones, locking switches it back to charging and unlocking switches it
 * on again, even with no cable attached. Each switch restarts adbd, and a service started over ADB
 * dies with it. That holds for every mode (tested on One UI 9: MTP, PTP, MIDI, RNDIS, NCM). Not every
 * phone does it, so the setting is only blamed once a drop has matched a lock or unlock that also
 * restarted adbd.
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

    /** The mode that was seen stopping the service on this device. Not part of settings backups. */
    const val KEY_PROVEN_MODE = "usb_default_mode_proven"

    /** The mode Home has already told the user about. Not part of settings backups. */
    const val KEY_NOTICE_SHOWN = "usb_default_mode_notice_shown"

    private const val READ = "dumpsys usb"

    /** How long adbd has been running, then the latest locks and unlocks (Android 9+). */
    internal const val READ_EVIDENCE = "ps -A -o ETIME,NAME | grep adbd; dumpsys usagestats | grep KEYGUARD_ | tail -n 100"
    private const val MATCH_MS = 10_000L
    private val ADBD_AGE = Regex("""(?m)^\s*(?:(\d+)-)?(?:(\d+):)?(\d+):(\d+)\s+adbd\s*$""")
    private val LOCK_TIME = Regex("""time="([\d-]+ [\d:]+)" type=KEYGUARD_""")
    private const val CLEAR = "svc usb setScreenUnlockedFunctions"

    // The dump lists the functions only when there are any, as KEY=MIDI or, for several, KEY=[ MTP ...
    // One it has no name for is a number: One UI 9 prints NCM as 0x400.
    private val FUNCTIONS = Regex("""screen_unlocked_functions=\s*(?:\[\s*)?([A-Za-z0-9_]+)""")
    private const val NCM_BIT = "0X400"
    private const val DUMP_MARKER = "device_manager="

    /** The default USB function in a `dumpsys usb` report, [NONE] when unset, null when it isn't such a report. */
    fun parse(dump: String?): String? {
        if (dump == null || DUMP_MARKER !in dump) return null
        return FUNCTIONS
            .find(dump)
            ?.groupValues
            ?.get(1)
            ?.uppercase()
            ?.let {
                when (it) {
                    NCM_BIT -> "NCM"
                    "0", "0X0" -> NONE
                    else -> it
                }
            } ?: NONE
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

    /** The mode that has stopped a service started over ADB, or null when none is known to. */
    fun conflict(): String? {
        // A root-started service isn't adbd's child, so it survives the switch.
        if (ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ROOT) return null
        val mode = (read() ?: lastRead())?.takeIf { it != NONE } ?: return null
        val prefs = ShizukuSettings.getPreferences() ?: return null
        if (prefs.getString(KEY_PROVEN_MODE, null) == mode) return mode
        val drops = DeactivationAdvisor.getRecentDrops()
        if (drops.isEmpty()) return null
        val evidence = DeviceOptimizer.runCommandOutput(READ_EVIDENCE) ?: return null
        if (!provesSwitch(evidence, drops, System.currentTimeMillis())) return null
        prefs.edit().putString(KEY_PROVEN_MODE, mode).apply()
        return mode
    }

    /** The mode already known to stop the service here. Reads only what was stored, so any thread may ask. */
    fun knownConflict(): String? {
        if (ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ROOT) return null
        val mode = lastRead()?.takeIf { it != NONE } ?: return null
        return mode.takeIf { ShizukuSettings.getPreferences()?.getString(KEY_PROVEN_MODE, null) == it }
    }

    /** When [fix] last switched the mode: with nothing plugged in, Android doesn't announce that one. */
    @Volatile
    private var ownSwitchMs = 0L

    /**
     * Whether a drop at [dropAt] is only USB changing mode, which restarts adbd: Android announced a
     * switch at [usbSwitchAt] (a cable, a car, a lock), or the phone was locked or unlocked at
     * [screenChangeAt] and its USB mode is known to do this, or [fix] made the switch. Not a crash to report.
     */
    fun explainsDrop(
        dropAt: Long,
        usbSwitchAt: Long,
        screenChangeAt: Long,
    ): Boolean {
        if (ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ROOT) return false
        return abs(dropAt - usbSwitchAt) <= MATCH_MS || abs(dropAt - ownSwitchMs) <= MATCH_MS || (abs(dropAt - screenChangeAt) <= MATCH_MS && knownConflict() != null)
    }

    /** Whether the Watchdog is set to start the service again after a drop. */
    fun comesBackByItself(): Boolean = ShizukuSettings.getWatchdog() && ShizukuSettings.isWatchdogAutoRestartEnabled()

    /**
     * Whether one of [drops] came with a lock or unlock and adbd restarted then or later. An adbd
     * older than the drop survived it, so the USB mode can't be the cause.
     */
    internal fun provesSwitch(
        evidence: String,
        drops: List<Long>,
        now: Long,
    ): Boolean {
        val age =
            ADBD_AGE
                .find(evidence)
                ?.groupValues
                ?.drop(1)
                ?.map { it.toLongOrNull() ?: 0L } ?: return false
        val adbdStart = now - (((age[0] * 24 + age[1]) * 60 + age[2]) * 60 + age[3]) * 1000
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val locks = LOCK_TIME.findAll(evidence).mapNotNull { runCatching { format.parse(it.groupValues[1])?.time }.getOrNull() }.toList()
        return drops.any { drop -> adbdStart >= drop - MATCH_MS && locks.any { abs(it - drop) <= MATCH_MS } }
    }

    /** The user wants this USB mode; Service Doctor keeps showing it, without counting it as a problem. */
    fun isKept(): Boolean = AdaptiveRecommendationManager.isDismissedById(ID)

    @Synchronized
    fun keep(context: Context) {
        AdaptiveRecommendationManager.setDismissed(ID)
        ShizukuIssues.clear(context, ShizukuIssues.KEY_USB_MODE)
    }

    /**
     * At every start: tell the user when this setting is known to stop the service and it has
     * dropped lately. A setting that never caused a stop isn't mentioned anywhere, and once Home
     * has shown the notice only Service Doctor still lists it.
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
        val prefs = ShizukuSettings.getPreferences()
        val shown = prefs?.getString(KEY_NOTICE_SHOWN, null)
        if (mode == null || mode == shown || isKept() || DeactivationAdvisor.getRecentDropCount() == 0) {
            ShizukuIssues.clear(context, ShizukuIssues.KEY_USB_MODE)
            return
        }
        val doctor = ShizukuIssues.openDoctorAction(context)
        ShizukuIssues.report(
            context,
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_USB_MODE,
                ShizukuIssues.Severity.PROBLEM,
                context.getString(if (comesBackByItself()) R.string.issue_usb_mode_title_restarts else R.string.issue_usb_mode_title_v2),
                context.getString(
                    if (comesBackByItself()) R.string.issue_usb_mode_text_restarts else R.string.issue_usb_mode_text_stays_off,
                    label(context, mode),
                ),
                listOf(doctor),
                doctor.intent,
                onShownOnHome = { prefs?.edit()?.putString(KEY_NOTICE_SHOWN, mode)?.apply() },
                onDontShowAgain = { keep(context.applicationContext) },
            ),
        )
    }

    /**
     * Sets the default to "No data transfer". That is itself a USB switch, so the service usually
     * dies before it can answer: wait for it to return and read the setting back.
     */
    suspend fun fix(context: Context): Boolean {
        ownSwitchMs = System.currentTimeMillis()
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
        val mode = read()
        val fixed = mode == NONE
        // Still the old mode: nothing was switched, so a crash now is a crash.
        if (mode != null && !fixed) ownSwitchMs = 0L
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
