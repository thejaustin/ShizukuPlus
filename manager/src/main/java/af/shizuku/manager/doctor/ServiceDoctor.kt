package af.shizuku.manager.doctor

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbPairingAccessibilityService
import af.shizuku.manager.adb.LocalNetworkPermission
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.home.tryEnableAccessibilityAutomatically
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.service.WatchdogService
import af.shizuku.manager.utils.DeactivationAdvisor
import af.shizuku.manager.utils.DeviceOptimizer
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.ProfileCopies
import af.shizuku.manager.utils.SamsungAutoBlocker
import af.shizuku.manager.utils.SettingsHelper
import af.shizuku.manager.utils.SettingsPage
import af.shizuku.manager.utils.ShizukuIssues
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.UsbModeGuard
import af.shizuku.telemetry.Telemetry
import android.Manifest
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

object ServiceDoctor {
    private val doctorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isAutoHealingActive = AtomicBoolean(false)

    data class CheckItem(
        val id: String,
        val title: String,
        val status: String,
        val ok: Boolean,
        val canAutoFix: Boolean = false,
        val autoFix: (suspend (Context) -> Boolean)? = null,
        val manualAction: ((Context) -> Unit)? = null,
        val tip: String? = null,
        // False for a fix that is only wanted when the user taps it, never in background healing.
        val autoHeal: Boolean = true,
        val optional: Boolean = false,
        val actionLabelRes: Int? = null,
    )

    data class DiagnosticResult(
        val checks: List<CheckItem>,
        val issuesCount: Int,
        val fixableCount: Int,
        val tips: List<String>,
    )

    data class AutoHealReport(
        val resolvedCount: Int,
        val appliedFixes: List<String>,
        val remainingIssues: List<String>,
        // Fixes that were tried and did not work; checks with no fix, or only a manual one, are
        // not in here (some never pass on some devices).
        val failedFixes: List<String> = emptyList(),
    )

    private fun trySecureSettingOff(
        context: Context,
        key: String,
    ): Boolean {
        if (!SettingsHelper.hasWriteSecureSettings(context)) return false
        return runCatching {
            Settings.Secure.putInt(context.contentResolver, key, 0)
            Settings.Secure.getInt(context.contentResolver, key, 1) == 0
        }.getOrDefault(false)
    }

    private fun confirmRemoveCopies(
        context: Context,
        copies: List<ProfileCopies.Copy>,
        names: String,
    ) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.profile_copies_remove_title)
            .setMessage(context.getString(R.string.profile_copies_remove_message, names))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.profile_copy_remove) { _, _ ->
                doctorScope.launch {
                    val removed = copies.map { ProfileCopies.remove(it) }.all { it }
                    withContext(Dispatchers.Main) {
                        Toast
                            .makeText(
                                context.applicationContext,
                                if (removed) R.string.profile_copies_removed else R.string.profile_copies_remove_failed,
                                Toast.LENGTH_LONG,
                            ).show()
                    }
                }
            }.show()
    }

    suspend fun runFullDiagnostics(context: Context): DiagnosticResult =
        withContext(Dispatchers.IO) {
            val checks = mutableListOf<CheckItem>()
            val tips = mutableListOf<String>()

            // 1. Background protection (battery optimization + Samsung sleeping apps)
            val bgState = DeviceOptimizer.backgroundState(context)
            val isIgnoring = bgState == DeviceOptimizer.BackgroundState.PROTECTED
            val bgCanFix = !isIgnoring && (DeviceOptimizer.hasPrivilegedShell() || SettingsHelper.hasWriteSecureSettings(context))
            checks.add(
                CheckItem(
                    id = "battery_optimization",
                    title = context.getString(R.string.doctor_check_battery),
                    status =
                        context.getString(
                            when (bgState) {
                                DeviceOptimizer.BackgroundState.PROTECTED -> R.string.doctor_status_ok
                                DeviceOptimizer.BackgroundState.RESTRICTED -> R.string.doctor_status_samsung_sleeping_restricted
                                DeviceOptimizer.BackgroundState.UNPROTECTED -> R.string.doctor_status_optimized
                            },
                        ),
                    ok = isIgnoring,
                    canAutoFix = bgCanFix,
                    autoFix = { ctx -> DeviceOptimizer.protectSelf(ctx) },
                    tip = if (!isIgnoring) "• " + context.getString(R.string.doctor_tip_battery) else null,
                ),
            )
            if (!isIgnoring) tips.add("• " + context.getString(R.string.doctor_tip_battery))

            // 2. Wireless ADB
            val adbPort = EnvironmentUtils.getAdbTcpPort()
            val adbOk = adbPort > 0
            val hasSecure = SettingsHelper.hasWriteSecureSettings(context)
            checks.add(
                CheckItem(
                    id = "wireless_adb",
                    title = context.getString(R.string.doctor_check_adb),
                    status = if (adbOk) "${context.getString(R.string.doctor_status_ok)} ($adbPort)" else context.getString(R.string.doctor_status_not_enabled),
                    ok = adbOk,
                    canAutoFix = !adbOk && hasSecure,
                    autoFix = { ctx ->
                        af.shizuku.manager.utils.SettingsHelper
                            .putGlobalSafely(ctx, Settings.Global.ADB_ENABLED, 1) and
                            af.shizuku.manager.utils.SettingsHelper
                                .putGlobalSafely(ctx, "adb_wifi_enabled", 1)
                    },
                    // Only when the user taps it. In background healing this turned USB and wireless
                    // debugging back on right after the user switched them off for a banking or
                    // ticket app that refuses to run with them on (#656, #677).
                    autoHeal = false,
                    tip = if (!adbOk && !EnvironmentUtils.isRooted()) "• " + context.getString(R.string.doctor_tip_adb) else null,
                ),
            )
            if (!adbOk && !EnvironmentUtils.isRooted()) tips.add("• " + context.getString(R.string.doctor_tip_adb))

            // 2b. Local Network Permission: enforced from Android 17; on 16 it was only an opt-in test.
            if (Build.VERSION.SDK_INT >= 37) {
                val lnpGranted = LocalNetworkPermission.granted(context)
                val lnpPermName = "ACCESS_LOCAL_NETWORK"
                val canAutoGrantLnp = !lnpGranted && DeviceOptimizer.hasPrivilegedShell()
                checks.add(
                    CheckItem(
                        id = "local_network",
                        title = context.getString(R.string.doctor_check_local_network),
                        status = if (lnpGranted) context.getString(R.string.doctor_status_ok) else context.getString(R.string.doctor_status_not_enabled),
                        ok = lnpGranted,
                        canAutoFix = canAutoGrantLnp,
                        autoFix = { ctx ->
                            val perm = LocalNetworkPermission.required()
                            if (perm != null) DeviceOptimizer.grantSelf(ctx, perm) else false
                        },
                        tip = if (!lnpGranted) "• " + context.getString(R.string.doctor_tip_local_network_v2, lnpPermName) else null,
                    ),
                )
                if (!lnpGranted) tips.add("• " + context.getString(R.string.doctor_tip_local_network_v2, lnpPermName))
            }

            // 3. Root Access: information, never a problem. Most devices can't be rooted, and ADB
            // mode does everything Shizuku+ needs. (Later: a device that can only be temp-rooted
            // could be offered adaptive repair that uses it while it lasts.)
            val isRooted = EnvironmentUtils.isRooted()
            val rootGranted =
                isRooted &&
                    runCatching {
                        com.topjohnwu.superuser.Shell
                            .isAppGrantedRoot() == true
                    }.getOrDefault(false)
            checks.add(
                CheckItem(
                    id = "root_access",
                    title = context.getString(R.string.doctor_check_root),
                    status =
                        context.getString(
                            when {
                                rootGranted -> R.string.doctor_status_ok
                                isRooted -> R.string.doctor_status_root_not_granted
                                else -> R.string.doctor_status_root_not_needed
                            },
                        ),
                    ok = true,
                    canAutoFix = false,
                ),
            )

            // 3b. Why recent starts failed (the most common causes in crash reports), with the
            // repair that fits. Tap-only: these change how Shizuku+ connects.
            if (!ShizukuStateMachine.isRunning()) {
                StartFailureLog.recent()?.let { recent -> startFailureCheck(context, recent)?.let(checks::add) }
            }

            // 4. Shizuku Server
            val isRunning = ShizukuStateMachine.isRunning()
            val canRestartServer = !isRunning && (isRooted || adbOk)
            checks.add(
                CheckItem(
                    id = "shizuku_server",
                    title = context.getString(R.string.doctor_check_server),
                    status = if (isRunning) context.getString(R.string.doctor_status_running) else context.getString(R.string.doctor_status_stopped),
                    ok = isRunning,
                    canAutoFix = canRestartServer,
                    autoFix = { ctx ->
                        ShizukuReceiverStarter.start(ctx, forceStart = true)
                        delay(3000)
                        ShizukuStateMachine.isRunning()
                    },
                    // Only when tapped. In background healing (run on every crash) this force-start
                    // raced Watchdog's own restart into a second server and could raise an ADB
                    // authorization dialog in the background. Restarts are Watchdog's job.
                    autoHeal = false,
                ),
            )

            // 5. Secure Settings (WRITE_SECURE_SETTINGS)
            val canAutoGrantSecure = !hasSecure && DeviceOptimizer.hasPrivilegedShell()
            checks.add(
                CheckItem(
                    id = "secure_settings",
                    title = context.getString(R.string.doctor_check_secure_settings),
                    status = if (hasSecure) context.getString(R.string.doctor_status_ok) else context.getString(R.string.doctor_status_not_enabled),
                    ok = hasSecure,
                    canAutoFix = canAutoGrantSecure,
                    autoFix = { ctx ->
                        DeviceOptimizer.grantSelf(ctx, Manifest.permission.WRITE_SECURE_SETTINGS)
                    },
                ),
            )

            // 5b. Accessibility (optional pairing helper)
            val isAccessibilityEnabled = SettingsHelper.isAccessibilityServiceEnabled(context, AdbPairingAccessibilityService::class.java)
            checks.add(
                CheckItem(
                    id = "accessibility_service",
                    title = context.getString(R.string.doctor_check_accessibility),
                    status = if (isAccessibilityEnabled) context.getString(R.string.doctor_status_ok) else context.getString(R.string.doctor_status_not_enabled),
                    ok = isAccessibilityEnabled,
                    canAutoFix = !isAccessibilityEnabled && (hasSecure || DeviceOptimizer.hasPrivilegedShell()),
                    autoFix = { ctx ->
                        ctx.tryEnableAccessibilityAutomatically()
                    },
                    // The pairing helper turns itself off a minute after Settings is left, so
                    // enabling it whenever the server stopped only re-armed it, over and over.
                    // Left to the user, who can allow it in Service Doctor.
                    autoHeal = ShizukuSettings.isDoctorHealPairingHelperEnabled(),
                    optional = true,
                    actionLabelRes = R.string.enable,
                ),
            )

            // 5c. Device Hardening & Doze Whitelisting
            val isHardeningActive = isIgnoring && hasSecure
            checks.add(
                CheckItem(
                    id = "device_hardening",
                    title = context.getString(R.string.doctor_check_device_hardening),
                    status = if (isHardeningActive) context.getString(R.string.doctor_status_ok) else context.getString(R.string.doctor_status_fix_available),
                    ok = isHardeningActive,
                    canAutoFix = !isHardeningActive && DeviceOptimizer.hasPrivilegedShell(),
                    autoFix = { ctx -> DeviceOptimizer.applyFixes(ctx) },
                ),
            )

            // 5d. Google Wallet, Messages (RCS) & Play Integrity: root traces Shizuku+ can cause.
            val wallet = WalletRepair.scan()
            val walletStatus =
                when {
                    wallet.suFiles && !wallet.suBridge -> context.getString(R.string.doctor_wallet_risk_tmp_su)
                    wallet.mocking -> context.getString(R.string.doctor_wallet_risk_magisk)
                    wallet.spoof -> context.getString(R.string.doctor_wallet_risk_spoof)
                    wallet.rootCompat -> context.getString(R.string.doctor_wallet_risk_root_compat)
                    wallet.suBridge -> context.getString(R.string.doctor_wallet_su_bridge_on)
                    else -> context.getString(R.string.doctor_wallet_ok)
                }
            checks.add(
                CheckItem(
                    id = "wallet_integrity",
                    title = context.getString(R.string.doctor_check_wallet_integrity),
                    status = walletStatus,
                    ok = !wallet.any,
                    canAutoFix = wallet.hasFault && DeviceOptimizer.hasPrivilegedShell(),
                    autoFix = { ctx ->
                        // Undoes the faults and refreshes; SU Bridge and Wallet's data are left to
                        // the Service Doctor dialog, where the user picks them.
                        WalletRepair.run(ctx, WalletRepair.defaultSteps(WalletRepair.scan()), remember = false)
                        true
                    },
                    // Turns off root-style settings the user chose; never behind their back.
                    autoHeal = false,
                    // SU Bridge on its own is a choice: shown, not counted as a problem.
                    optional = !wallet.hasFault && wallet.suBridge,
                    actionLabelRes = if (wallet.any) null else R.string.doctor_button_run,
                    tip = if (wallet.any) "• " + context.getString(R.string.doctor_tip_wallet_integrity) else null,
                ),
            )
            if (wallet.hasFault) tips.add("• " + context.getString(R.string.doctor_tip_wallet_integrity))

            // 6. Xiaomi Restricted ADB + HyperOS background kill
            if (EnvironmentUtils.isXiaomi()) {
                checks.add(
                    CheckItem(
                        id = "xiaomi_adb",
                        title = context.getString(R.string.doctor_check_xiaomi_adb),
                        status = context.getString(R.string.doctor_status_xiaomi_adb_unknown),
                        ok = false,
                        // Can't be read, so a reminder rather than a detected problem.
                        optional = true,
                        canAutoFix = false,
                        tip = "• " + context.getString(R.string.doctor_tip_xiaomi),
                    ),
                )
                tips.add("• " + context.getString(R.string.doctor_tip_xiaomi))

                checks.add(
                    CheckItem(
                        id = "xiaomi_autostart",
                        title = context.getString(R.string.doctor_check_xiaomi_autostart),
                        status = context.getString(R.string.doctor_status_xiaomi_autostart_unknown),
                        ok = false,
                        // Can't be read, so a reminder rather than a detected problem.
                        optional = true,
                        canAutoFix = false,
                        tip = "• " + context.getString(R.string.doctor_tip_xiaomi_battery_v2),
                    ),
                )
                tips.add("• " + context.getString(R.string.doctor_tip_xiaomi_battery_v2))
            }

            // 6b. Oppo/OnePlus Restricted ADB (ColorOS/OxygenOS)
            if (EnvironmentUtils.isOppo() || EnvironmentUtils.isOnePlus()) {
                checks.add(
                    CheckItem(
                        id = "oppo_permission",
                        title = context.getString(R.string.doctor_check_oppo_permission),
                        status = context.getString(R.string.doctor_status_manual_check),
                        ok = false,
                        // Can't be read, so a reminder rather than a detected problem.
                        optional = true,
                        canAutoFix = false,
                        tip = "• " + context.getString(R.string.doctor_tip_oppo_permission_v2),
                    ),
                )
                tips.add("• " + context.getString(R.string.doctor_tip_oppo_permission_v2))

                checks.add(
                    CheckItem(
                        id = "oppo_battery",
                        title = context.getString(R.string.doctor_check_oppo_battery),
                        status = context.getString(R.string.doctor_status_oppo_battery_unknown),
                        ok = false,
                        // Can't be read, so a reminder rather than a detected problem.
                        optional = true,
                        canAutoFix = false,
                        tip = "• " + context.getString(R.string.doctor_tip_oppo_battery),
                    ),
                )
                tips.add("• " + context.getString(R.string.doctor_tip_oppo_battery))
            }

            // 6c. TCL Device Polish
            if (EnvironmentUtils.isTCL()) {
                checks.add(
                    CheckItem(
                        id = "tcl_autostart",
                        title = context.getString(R.string.doctor_check_tcl_autostart),
                        status = context.getString(R.string.doctor_status_tcl_autostart_unknown),
                        ok = false,
                        // Can't be read, so a reminder rather than a detected problem.
                        optional = true,
                        canAutoFix = false,
                        tip = "• " + context.getString(R.string.doctor_tip_tcl_background),
                    ),
                )
                tips.add("• " + context.getString(R.string.doctor_tip_tcl_background))
            }

            // 7. Samsung Auto Blocker (One UI 6.1+)
            if (EnvironmentUtils.isSamsung()) {
                val oneUi = EnvironmentUtils.getOneUiVersion()

                // Auto Blocker is Samsung's own: writing its settings key only desyncs it, so the
                // fix opens its screen. Unknown (unreadable) is a manual check with that button,
                // never OK.
                fun statusText(
                    state: SamsungAutoBlocker.State,
                    onText: Int,
                ) = when (state) {
                    SamsungAutoBlocker.State.OFF -> context.getString(R.string.doctor_status_ok)
                    SamsungAutoBlocker.State.ON -> context.getString(onText)
                    SamsungAutoBlocker.State.UNKNOWN -> context.getString(R.string.doctor_status_manual_check)
                }
                val autoBlocker = SamsungAutoBlocker.state(context)
                checks.add(
                    CheckItem(
                        id = "samsung_autoblocker",
                        title = context.getString(R.string.doctor_check_samsung_autoblocker),
                        status = statusText(autoBlocker, R.string.doctor_status_autoblocker_on),
                        ok = autoBlocker == SamsungAutoBlocker.State.OFF,
                        manualAction = { ctx -> SettingsPage.Samsung.AutoBlocker.launch(ctx) },
                    ),
                )

                if (oneUi >= 8 && autoBlocker == SamsungAutoBlocker.State.ON) {
                    val maxRestrictions = SamsungAutoBlocker.maxRestrictionsState(context)
                    checks.add(
                        CheckItem(
                            id = "samsung_max_restrictions",
                            title = context.getString(R.string.doctor_check_samsung_max_restrictions),
                            status = statusText(maxRestrictions, R.string.doctor_status_samsung_max_restrictions_on),
                            ok = maxRestrictions == SamsungAutoBlocker.State.OFF,
                            manualAction = { ctx -> SettingsPage.Samsung.AutoBlocker.launch(ctx) },
                        ),
                    )
                }

                if (oneUi >= 6) {
                    if (autoBlocker != SamsungAutoBlocker.State.OFF) {
                        tips.add("• " + context.getString(R.string.doctor_tip_samsung_autoblocker_v2))
                        if (oneUi >= 8) tips.add("• " + context.getString(R.string.doctor_tip_oneui8_max_restrictions_v2))
                    }
                    tips.add("• " + context.getString(R.string.doctor_tip_oneui_connectivity))
                }
            }

            // 8. Copies in other profiles: this app being one, or others the server can see (#777).
            // Never removed without asking, someone may have put it there on purpose.
            if (ProfileCopies.isThisACopy) {
                checks.add(
                    CheckItem(
                        id = "profile_copy_self",
                        title = context.getString(R.string.profile_copy_title),
                        status = context.getString(R.string.doctor_status_detected),
                        ok = false,
                        tip = "• " + context.getString(R.string.profile_copy_summary),
                        manualAction = { ctx -> ProfileCopies.askToRemoveThisCopy(ctx) },
                        actionLabelRes = R.string.profile_copy_remove,
                    ),
                )
            } else {
                val copies = ProfileCopies.findOthers(context)
                if (copies.isNotEmpty()) {
                    val names = copies.joinToString { it.userName.ifBlank { it.userId.toString() } }
                    checks.add(
                        CheckItem(
                            id = "profile_copies",
                            title = context.getString(R.string.profile_copies_found_title),
                            status = names,
                            ok = false,
                            optional = true,
                            tip = "• " + context.getString(R.string.profile_copies_found_tip, names),
                            manualAction = { ctx -> confirmRemoveCopies(ctx, copies, names) },
                            actionLabelRes = R.string.profile_copy_remove,
                        ),
                    )
                }
            }

            // 8b. SU Bridge — Android 16+ ADB mode limitation
            // Excluded from Service Doctor fixes: SU Bridge is an optional root style setting.
            // Only report informational status if SU Bridge is actively enabled by the user.
            if (Build.VERSION.SDK_INT >= 36 && ShizukuSettings.isSuBridgeEnabled()) {
                val isAdbMode =
                    try {
                        Shizuku.pingBinder() && Shizuku.getUid() == 2000
                    } catch (_: Exception) {
                        false
                    }
                if (isAdbMode) {
                    val hasExportedPath = ShizukuSettings.getExportDirUri() != null
                    checks.add(
                        CheckItem(
                            id = "su_bridge_a16",
                            title = context.getString(R.string.doctor_check_su_bridge_a16),
                            status =
                                if (hasExportedPath) {
                                    context.getString(R.string.doctor_status_ok) + " — " + context.getString(R.string.doctor_status_su_bridge_path_set)
                                } else {
                                    context.getString(R.string.doctor_status_su_bridge_no_path)
                                },
                            ok = true,
                            canAutoFix = false,
                            tip = null,
                        ),
                    )
                }
            }

            // 9. Background Limits (Android 9+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val am = context.getSystemService(android.app.ActivityManager::class.java)
                val isRestricted = am?.isBackgroundRestricted == true
                checks.add(
                    CheckItem(
                        id = "background_limits",
                        title = context.getString(R.string.doctor_check_background),
                        status = if (isRestricted) context.getString(R.string.doctor_status_optimized) else context.getString(R.string.doctor_status_ok),
                        ok = !isRestricted,
                        canAutoFix = isRestricted && DeviceOptimizer.hasPrivilegedShell(),
                        autoFix = { ctx -> DeviceOptimizer.protectSelf(ctx) },
                    ),
                )
                if (isRestricted) tips.add("• " + context.getString(R.string.doctor_tip_background_restricted))
            }

            // 10. Phantom process limit (Android 12+): information, never a problem. It covers what
            // apps start themselves (Termux); the server is adbd's child, so it is never counted.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val lifted = DeviceOptimizer.phantomLimitLifted()
                val tip = "• " + context.getString(R.string.doctor_tip_phantom_process_v2)
                checks.add(
                    CheckItem(
                        id = "phantom_process",
                        title = context.getString(R.string.doctor_check_phantom_process),
                        status =
                            context.getString(
                                when (lifted) {
                                    true -> R.string.doctor_status_ok
                                    false -> R.string.doctor_status_phantom_limited
                                    null -> R.string.doctor_status_manual_check
                                },
                            ),
                        ok = true,
                        canAutoFix = lifted == false,
                        autoFix = { DeviceOptimizer.liftPhantomLimit() },
                        tip = if (lifted == false) tip else null,
                    ),
                )
                if (lifted == false) tips.add(tip)
            }

            // 11. Samsung Auto Restart & Sleeping Apps
            if (EnvironmentUtils.isSamsung()) {
                tips.add("• " + context.getString(R.string.doctor_tip_samsung_optimization_v2))
                tips.add("• " + context.getString(R.string.doctor_tip_samsung_sleeping))
            }

            // Dropped lately and nothing is set to start it again: say that the app can.
            if (DeactivationAdvisor.getRecentDropCount() > 0 && !UsbModeGuard.comesBackByItself()) {
                checks.add(
                    CheckItem(
                        id = "auto_restart",
                        title = context.getString(R.string.doctor_check_auto_restart),
                        status = context.getString(R.string.doctor_status_auto_restart_off),
                        ok = false,
                        canAutoFix = true,
                        autoFix = { ctx ->
                            val hadWatchdog = ShizukuSettings.getWatchdog()
                            val hadRestart = ShizukuSettings.isWatchdogAutoRestartEnabled()

                            fun setRestart(on: Boolean) =
                                ShizukuSettings
                                    .getPreferences()
                                    .edit()
                                    .putBoolean(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART, on)
                                    .apply()
                            setRestart(true)
                            ShizukuSettings.setWatchdog(ctx, true)
                            // Android can refuse the start, and then nothing would restart anything.
                            // Put both settings back, or this row would go away with nothing fixed.
                            val running = WatchdogService.awaitRunning()
                            if (!running) {
                                setRestart(hadRestart)
                                if (!hadWatchdog) ShizukuSettings.setWatchdog(ctx, false)
                            }
                            running && UsbModeGuard.comesBackByItself()
                        },
                        // Off is the user's choice: only when tapped.
                        autoHeal = false,
                        actionLabelRes = R.string.doctor_action_turn_on,
                    ),
                )
            }

            // 12. Default USB mode: switches at every lock and unlock, restarting adbd each time.
            // Last, because the fix restarts the service the other fixes need.
            UsbModeGuard.conflict()?.let { mode ->
                val kept = UsbModeGuard.isKept()
                val comesBack = UsbModeGuard.comesBackByItself()
                val tip = "• " + context.getString(R.string.doctor_tip_usb_mode, UsbModeGuard.label(context, mode))
                checks.add(
                    CheckItem(
                        id = UsbModeGuard.ID,
                        title = context.getString(R.string.doctor_check_usb_mode),
                        status =
                            context.getString(
                                if (comesBack) R.string.doctor_status_usb_mode_restarts else R.string.doctor_status_usb_mode,
                                UsbModeGuard.label(context, mode),
                            ),
                        ok = false,
                        canAutoFix = DeviceOptimizer.hasPrivilegedShell(),
                        autoFix = { ctx -> UsbModeGuard.fix(ctx) },
                        // The user picked this mode, and the fix restarts the service: only when tapped.
                        autoHeal = false,
                        optional = kept || comesBack,
                        tip = tip,
                    ),
                )
                if (!kept && !comesBack) tips.add(tip)
            }

            val issues = checks.count { !it.ok && !it.optional }
            val fixable = checks.count { !it.ok && !it.optional && it.canAutoFix }
            DiagnosticResult(checks, issues, fixable, tips)
        }

    private fun startFailureCheck(
        context: Context,
        recent: StartFailureLog.Recent,
    ): CheckItem? =
        when (recent.kind) {
            StartFailureLog.Kind.MDNS_TIMEOUT ->
                if (recent.count < 2 || ShizukuSettings.getTcpMode()) {
                    null
                } else {
                    CheckItem(
                        id = "start_mdns_timeout",
                        title = context.getString(R.string.doctor_check_port_discovery),
                        status = context.getString(R.string.doctor_status_port_discovery_failed, recent.count),
                        ok = false,
                        canAutoFix = true,
                        autoHeal = false,
                        autoFix = {
                            ShizukuSettings.setTcpMode(true)
                            ShizukuSettings.setTcpPort(5555)
                            true
                        },
                        tip = "• " + context.getString(R.string.doctor_tip_port_discovery),
                    )
                }
            StartFailureLog.Kind.AUTH_TIMEOUT, StartFailureLog.Kind.ADB_KEY ->
                if (recent.kind == StartFailureLog.Kind.AUTH_TIMEOUT && recent.count < 2) {
                    null
                } else {
                    CheckItem(
                        id = "start_adb_key",
                        title = context.getString(R.string.doctor_check_adb_key),
                        status =
                            context.getString(
                                if (recent.kind == StartFailureLog.Kind.ADB_KEY) R.string.doctor_status_adb_key_broken else R.string.doctor_status_adb_auth_unanswered,
                            ),
                        ok = false,
                        canAutoFix = true,
                        autoHeal = false,
                        autoFix = {
                            af.shizuku.manager.adb.AdbKeyReset
                                .reset()
                                .also { if (it) StartFailureLog.clear() }
                        },
                        tip = "• " + context.getString(R.string.doctor_tip_adb_key),
                    )
                }
        }

    /** Fixes the user unchecked in "Fix all"; background self-healing skips them too. */
    fun excludedFixes(): Set<String> = ShizukuSettings.getPreferences()?.getStringSet(KEY_EXCLUDED_FIXES, null)?.toSet() ?: emptySet()

    fun setExcludedFixes(ids: Set<String>) {
        ShizukuSettings
            .getPreferences()
            ?.edit()
            ?.putStringSet(KEY_EXCLUDED_FIXES, ids)
            ?.apply()
    }

    private const val KEY_EXCLUDED_FIXES = "doctor_excluded_fixes"

    /** Checks "Fix all" can repair right now: failing, non-optional, with an automatic fix. */
    fun fixableChecks(diag: DiagnosticResult): List<CheckItem> = diag.checks.filter { !it.ok && !it.optional && it.canAutoFix && it.autoFix != null }

    /**
     * [tapped]: the user pressed "Fix all", so fixes kept out of background healing run too.
     * [only]: the fixes the user picked; null means all of them except [excludedFixes].
     */
    suspend fun autoHeal(
        context: Context,
        onProgress: ((step: String) -> Unit)? = null,
        tapped: Boolean = false,
        only: Set<String>? = null,
    ): AutoHealReport =
        withContext(Dispatchers.IO) {
            val applied = mutableListOf<String>()
            val remaining = mutableListOf<String>()
            val failed = mutableListOf<String>()

            val diag = runFullDiagnostics(context)
            val excluded = if (only == null) excludedFixes() else emptySet()
            for (check in diag.checks) {
                val chosen = if (only != null) check.id in only else check.id !in excluded
                if (!check.ok && check.canAutoFix && (check.autoHeal || tapped) && check.autoFix != null && chosen) {
                    onProgress?.invoke(check.title)
                    try {
                        val success = check.autoFix.invoke(context)
                        if (success) {
                            applied.add(check.title)
                            Timber.d("ServiceDoctor: Auto-healed ${check.id}")
                        } else {
                            remaining.add(check.title)
                            failed.add(check.title)
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "ServiceDoctor: Failed auto-healing ${check.id}")
                        remaining.add(check.title)
                        failed.add(check.title)
                    }
                } else if (!check.ok) {
                    remaining.add(check.title)
                }
            }

            // Post-healing verification
            val postDiag = runFullDiagnostics(context)
            val resolvedCount = applied.size

            try {
                ActivityLogManager.log(
                    "ServiceDoctor",
                    context.packageName,
                    "Adaptive Auto-Repair completed: $resolvedCount fixed, ${postDiag.issuesCount} remaining",
                )
            } catch (_: Exception) {
            }

            AutoHealReport(resolvedCount, applied, remaining, failed)
        }

    fun triggerAdaptiveAutoHealAsync(context: Context) {
        if (!ShizukuSettings.isAdaptiveDoctorAutoHealEnabled()) return
        if (isAutoHealingActive.compareAndSet(false, true)) {
            doctorScope.launch {
                try {
                    Telemetry.addBreadcrumb(
                        message = "ServiceDoctor: Triggering adaptive background self-healing",
                        category = "shizuku.doctor",
                    )
                    delay(1500) // Brief delay to let transient state settle
                    val report = autoHeal(context)
                    Timber.i("ServiceDoctor adaptive background healing: ${report.resolvedCount} fixed")
                    reportFailedFixes(context, report.failedFixes)
                } catch (e: Exception) {
                    Timber.w(e, "ServiceDoctor adaptive healing exception")
                } finally {
                    isAutoHealingActive.set(false)
                }
            }
        }
    }

    /**
     * Background self-healing could not fix [failed] (empty: everything it tried worked). Shown
     * through the helper notifications when the user asked for it; a manual run is not reported,
     * as its results are already on screen.
     */
    fun reportFailedFixes(
        context: Context,
        failed: List<String>,
    ) {
        if (failed.isEmpty() || !ShizukuSettings.isDoctorReportFailedFixesEnabled()) {
            ShizukuIssues.clear(context, ShizukuIssues.KEY_DOCTOR)
            return
        }
        ShizukuIssues.report(
            context,
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_DOCTOR,
                ShizukuIssues.Severity.PROBLEM,
                context.resources.getQuantityString(R.plurals.issue_doctor_failed_title, failed.size, failed.size),
                failed.joinToString(", "),
                listOf(ShizukuIssues.openDoctorAction(context)),
                ShizukuIssues.openDoctorAction(context).intent,
            ),
        )
    }
}
