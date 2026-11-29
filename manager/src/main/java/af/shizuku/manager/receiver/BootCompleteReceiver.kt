package af.shizuku.manager.receiver

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.RootCompatHelper
import af.shizuku.manager.service.WatchdogService
import af.shizuku.manager.utils.HeadlessLogger
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.UserStopFlag
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

class BootCompleteReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        val handled =
            when (action) {
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_LOCKED_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_USER_PRESENT,
                "android.intent.action.QUICKBOOT_POWERON",
                "com.htc.intent.action.QUICKBOOT_POWERON",
                -> true
                else -> false
            }
        if (!handled) return

        Timber.tag("BootCompleteReceiver").i("Triggered by: $action")
        HeadlessLogger.init(context)
        HeadlessLogger.i("Boot", "received ${action.substringAfterLast('.')}")

        // An unlock: the server may have died while the device was locked or asleep, and a boot
        // start that could not run before the unlock (the FBE unlock, the keyguard) runs now. A
        // plain start, so the one-prompt marker and a start already holding adbd's dialog apply,
        // and a deliberate stop (UserStopFlag) holds until the next boot or start by hand.
        if (action == Intent.ACTION_USER_PRESENT) {
            val um = context.getSystemService(android.os.UserManager::class.java)
            if (um != null && !um.isUserUnlocked) return

            if (ShizukuSettings.getWatchdog()) {
                try {
                    if (!WatchdogService.isRunning()) {
                        WatchdogService.start(context)
                    }
                    WatchdogAlarmReceiver.schedule(context)
                } catch (e: Exception) {
                    Timber.tag("BootCompleteReceiver").w(e, "Watchdog start on USER_PRESENT skipped")
                }
            }

            // One network prompt per boot: while the wireless debugging restore is watching for
            // what ends its stop, the unlock is its to answer (WirelessDebugging.watchUnlock), and
            // a start from here would write adb_wifi_enabled=1 again and raise a second prompt.
            if (af.shizuku.manager.adb.WirelessDebugging
                    .ownsUnlock(context)
            ) {
                HeadlessLogger.i("Boot", "unlock: the wireless debugging restore is watching and answers it; no start from here")
                return
            }

            // If Watchdog auto-restart is enabled and the server died while locked/sleeping,
            // revive it immediately upon unlock instead of waiting for the 15-minute alarm.
            if (ShizukuSettings.getWatchdog() && ShizukuSettings.isWatchdogAutoRestartEnabled() && !UserStopFlag.isSet()) {
                if (!ShizukuStateMachine.isRunning() && ShizukuStateMachine.get() != ShizukuStateMachine.State.STARTING) {
                    Timber.tag("BootCompleteReceiver").i("User unlocked device while server stopped — triggering Watchdog revival")
                    HeadlessLogger.i("Boot", "unlock with the server down: the Watchdog's restart")
                    try {
                        ShizukuReceiverStarter.start(context)
                    } catch (e: Exception) {
                        Timber.tag("BootCompleteReceiver").w(e, "Watchdog revival on USER_PRESENT failed")
                        HeadlessLogger.w("Boot", "unlock start failed: ${HeadlessLogger.brief(e)}")
                    }
                    return
                }
            }

            if (!ShizukuSettings.getStartOnBoot(context) || UserStopFlag.isSet()) return
            if (ShizukuStateMachine.isRunning() || ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) return
            Timber.tag("BootCompleteReceiver").i("User unlocked device while Shizuku is stopped — triggering start on boot")
            HeadlessLogger.i("Boot", "unlock with the server down: the start on boot")
            try {
                ShizukuReceiverStarter.start(context)
            } catch (e: Exception) {
                Timber.tag("BootCompleteReceiver").w(e, "USER_PRESENT auto-start failed")
                HeadlessLogger.w("Boot", "unlock start failed: ${HeadlessLogger.brief(e)}")
            }
            return
        }
        // LOCKED_BOOT_COMPLETED fires before credential-encrypted storage is unlocked, so prefs
        // (launch mode, shell commands, etc.) are unavailable. Attempting to start here would either
        // crash or spawn a server using stale defaults, and BOOT_COMPLETED fires seconds later once
        // the user unlocks and handles the actual start (#504). Skip auto-start for LOCKED_BOOT_COMPLETED.
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            if (action == Intent.ACTION_BOOT_COMPLETED) {
                // A real boot ends a deliberate stop: "start on boot" is the user's standing
                // choice (see UserStopFlag). The QUICKBOOT actions, which any app can send, end
                // nothing.
                UserStopFlag.clear()
            }
            val shouldStartOnBoot =
                ShizukuSettings.getStartOnBoot(context) ||
                    (ShizukuSettings.getWatchdog() && ShizukuSettings.isWatchdogAutoRestartEnabled())
            if (shouldStartOnBoot && !UserStopFlag.isSet()) {
                try {
                    // A real boot may raise adbd's authorisation dialog once more; the unprotected
                    // QUICKBOOT actions, which any app can send, may not reset that.
                    if (action == Intent.ACTION_BOOT_COMPLETED) {
                        af.shizuku.manager.adb.AdbAuthWait
                            .clearUnanswered()
                        // One automatic wireless debugging network prompt per boot; all of its
                        // records are per boot.
                        af.shizuku.manager.adb.WirelessDebugging
                            .onBoot(context)
                    }
                    ShizukuReceiverStarter.start(context)
                } catch (e: Exception) {
                    Timber.tag("BootCompleteReceiver").w(e, "Auto-start skipped (service not ready, e.g. direct boot)")
                    HeadlessLogger.w("Boot", "auto-start skipped: ${HeadlessLogger.brief(e)}")
                }
            } else {
                Timber.tag("BootCompleteReceiver").d("Start on boot disabled or user stopped; skipping boot start")
                HeadlessLogger.i("Boot", "no start: start on boot is off (user_stopped=${UserStopFlag.isSet()})")
                // A reboot kills the process before ShizukuStateMachine can run its STOPPING hook, so
                // the "auto-disable USB debugging" preference would otherwise never be applied.
                if (action == Intent.ACTION_BOOT_COMPLETED) disableUsbDebuggingIfRequested(context)
            }
            // The direct start above is one shot; on slow or unattended devices (FBE unlock,
            // network authorization, pairing) it fails and nothing retries until the next
            // reboot. Keep retrying in the background until Shizuku is up or the user turns
            // start-on-boot off.
            // Only the protected system broadcast arms it: the QUICKBOOT actions are
            // unprotected and any app could use them to re-arm a retry loop.
            if (action == Intent.ACTION_BOOT_COMPLETED) {
                BootRetryWorker.schedule(context)
                HeadlessLogger.i("Boot", "boot retry scheduled")
            }
        } else {
            Timber.tag("BootCompleteReceiver").d("LOCKED_BOOT_COMPLETED — deferring start to BOOT_COMPLETED")
        }
        try {
            if (ShizukuSettings.getWatchdog()) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    // Android 15 refuses this foreground service type from a boot receiver; the
                    // worker starts it once the app may.
                    af.shizuku.manager.worker.WatchdogWorker
                        .scheduleOneTimeHeal(context.applicationContext)
                } else {
                    WatchdogService.start(context)
                }
                // Exact alarms don't survive a reboot; re-arm the external watchdog (#415, #417).
                WatchdogAlarmReceiver.schedule(context)
            }
        } catch (e: Exception) {
            // startForegroundService can be refused during direct boot / from background — expected.
            Timber.tag("BootCompleteReceiver").w(e, "Watchdog start skipped")
            HeadlessLogger.w("Boot", "watchdog start skipped: ${HeadlessLogger.brief(e)}")
        }
        // Restart AutomationService if any automation rules were configured before the reboot.
        if (ShizukuSettings.hasAnyAutomationRulesConfigured()) {
            try {
                af.shizuku.manager.automation.AutomationService
                    .startIfNeeded(context)
            } catch (e: Exception) {
                Timber.tag("BootCompleteReceiver").w(e, "AutomationService start skipped")
            }
        }
        // Re-applies TCP mode / On-Device ADB TCP / Local ADB Proxy directly, not just via the
        // ShizukuStateMachine RUNNING collector in ShizukuApplication: a root-started adbd never
        // fires that collector (no Shizuku binder involved), so without this it stayed off until
        // the user manually re-toggled the setting after every reboot.
        af.shizuku.manager.service.AdbProxyService
            .reapplyPersistedTcpSettings(context)
        if (action == Intent.ACTION_MY_PACKAGE_REPLACED && ShizukuSettings.isSuBridgeEnabled()) {
            // The su/rish_shizuku.dex bridge deployed to /data/local/tmp is version-specific
            // bytecode compiled against this exact APK build; previously it was only ever
            // refreshed when the user manually reopened Root Compatibility settings, so an app
            // update left every existing SU Bridge user running a stale dex against the new
            // server until they happened to revisit that screen (#423 - "script" callers started
            // getting a null newProcess() result after updating). Re-deploy on every self-update
            // for users who already opted into the bridge; deployBridgeToTmp() no-ops safely if
            // Shizuku isn't up yet (best-effort, same as the starter/watchdog calls above).
            val appContext = context.applicationContext
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    RootCompatHelper.deployBridgeToTmp(appContext)
                } catch (e: Exception) {
                    Timber.tag("BootCompleteReceiver").w(e, "SU bridge redeploy skipped")
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun disableUsbDebuggingIfRequested(context: Context) {
        if (!ShizukuSettings.getAutoDisableUsbDebugging()) return
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            af.shizuku.manager.adb.AdbServerPin
                .putSetting(context, android.provider.Settings.Global.ADB_ENABLED, 0)
        } catch (e: Exception) {
            Timber.tag("BootCompleteReceiver").w(e, "Boot-time USB debugging disable failed")
        }
    }
}
