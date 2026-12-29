package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ShizukuSettings.Keys.*
import af.shizuku.manager.app.SnackbarHelper
import af.shizuku.manager.home.StartMethod
import af.shizuku.manager.home.StartPlanner
import af.shizuku.manager.service.AdbProxyService
import af.shizuku.manager.service.ShizukuLiveService
import af.shizuku.manager.service.WatchdogService
import af.shizuku.manager.utils.DeviceOptimizer
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.LiveActivityNotificationManager
import af.shizuku.manager.utils.NetworkTrust
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.TcpNetworkGuard
import af.shizuku.manager.utils.UsbModeGuard
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BehaviorSettingsFragment :
    BaseSettingsFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener {
    companion object {
        private const val TAG = "BehaviorSettingsFragment"
    }

    override fun getTitle(): CharSequence? = getString(R.string.settings_main_nav_startup_behavior_title)

    private lateinit var startOnBootPreference: TwoStatePreference
    private lateinit var watchdogPreference: TwoStatePreference
    private lateinit var deviceHardeningPreference: TwoStatePreference
    private lateinit var wirelessAdbPreference: WirelessAdbPreference
    private lateinit var networkCategory: CollapsiblePreferenceCategory
    private lateinit var startupCategory: CollapsiblePreferenceCategory

    // True when TCP mode is logically available on this device (TLS-capable or TV).
    // The Wireless ADB card is hidden otherwise, and always in root mode.
    private var tcpModeAvailable = false

    private val watchdogRunningListener: (Boolean) -> Unit = {
        syncWatchdogPreference()
    }

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_behavior, rootKey)
        val context = requireContext()

        startOnBootPreference = requireNotNull(findPreference(KEY_START_ON_BOOT))
        watchdogPreference = requireNotNull(findPreference(KEY_WATCHDOG))
        deviceHardeningPreference = requireNotNull(findPreference(KEY_DEVICE_HARDENING_ENABLED))
        wirelessAdbPreference = requireNotNull(findPreference("wireless_adb_card"))
        // Wireless & ADB group (key kept from the old "ADB connection" category).
        networkCategory = requireNotNull(findPreference("category_adb_connection"))
        startupCategory = requireNotNull(findPreference("category_startup"))

        setUpStartMethod()

        startOnBootPreference.apply {
            isChecked = ShizukuSettings.getStartOnBoot(context)
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) {
                    val doToggle = {
                        maybeToggleSecureSetting(newValue) { secureResult ->
                            if (secureResult) {
                                maybeToggleBatterySensitiveSetting(newValue) { batteryResult ->
                                    if (batteryResult) {
                                        ShizukuSettings.setStartOnBoot(context, newValue)
                                        isChecked = ShizukuSettings.getStartOnBoot(context)
                                    }
                                }
                            }
                        }
                    }
                    // https://r.android.com/2128832
                    if (newValue &&
                        !EnvironmentUtils.isTelevision() &&
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                    ) {
                        showDialog(
                            MaterialAlertDialogBuilder(context)
                                .setTitle(android.R.string.dialog_alert_title)
                                .setMessage(R.string.settings_start_on_boot_bug)
                                .setPositiveButton(android.R.string.ok) { _, _ -> doToggle() }
                                .setNegativeButton(android.R.string.cancel) { _, _ -> isChecked = !newValue },
                        )
                    } else {
                        doToggle()
                    }
                }
                false
            }
        }

        watchdogPreference.apply {
            syncWatchdogPreference()
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) {
                    maybeToggleBatterySensitiveSetting(newValue) { result ->
                        if (result) {
                            ShizukuSettings.setWatchdog(context, newValue)
                            syncWatchdogPreference()
                            if (!newValue) warnIfUsbModeStopsService()
                        }
                    }
                }
                false
            }
        }

        findPreference<TwoStatePreference>(ShizukuSettings.Keys.KEY_WATCHDOG_AUTO_RESTART)?.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == false) warnIfUsbModeStopsService()
            true
        }

        findPreference<Preference>("startup_scripts")?.setOnPreferenceClickListener {
            startActivity(Intent(context, af.shizuku.manager.scripting.ScriptingActivity::class.java))
            true
        }

        findPreference<TwoStatePreference>(ShizukuSettings.Keys.KEY_SCOPES_BLOCK_SHELL)?.apply {
            isChecked = ShizukuSettings.isScopesBlockShellEnabled()
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) {
                    ShizukuSettings.setScopesBlockShellEnabled(newValue)
                    isChecked = newValue
                }
                false
            }
        }

        deviceHardeningPreference.apply {
            isChecked = ShizukuSettings.isDeviceHardeningEnabled()
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) {
                    ShizukuSettings.setDeviceHardeningEnabled(newValue)
                    isChecked = newValue
                    if (newValue) {
                        lifecycleScope.launch {
                            val success = DeviceOptimizer.applyFixes(context)
                            if (success) {
                                notifyUser(R.string.device_hardening_applied)
                            }
                        }
                    }
                }
                true
            }
        }

        setupWirelessAdbCard()

        findPreference<TwoStatePreference>(KEY_AUTO_DISABLE_USB_DEBUGGING)?.apply {
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) {
                    maybeToggleSecureSetting(newValue) { result ->
                        if (result) {
                            isChecked = newValue
                        }
                    }
                }
                false
            }
        }

        findPreference<androidx.preference.ListPreference>("assistant_level")?.apply {
            val prefs = ShizukuSettings.getPreferences()
            refreshAssistantLevel()
            setOnPreferenceChangeListener { _, newValue ->
                val level =
                    af.shizuku.manager.utils.AssistantLevel
                        .of(newValue as? String)
                level.apply(prefs)
                // The switches below read their own keys; refresh them to match the preset.
                findPreference<androidx.preference.ListPreference>("helper_notifications")?.value = ShizukuSettings.getHelperNotificationLevel()
                findPreference<androidx.preference.TwoStatePreference>("problems_on_home")?.isChecked = ShizukuSettings.isProblemsOnHomeEnabled()
                val app = requireContext().applicationContext
                view?.post {
                    af.shizuku.manager.utils.ShizukuIssues
                        .render(app)
                }
                true
            }
        }

        findPreference<androidx.preference.ListPreference>("helper_notifications")?.apply {
            value = ShizukuSettings.getHelperNotificationLevel()
            summaryProvider =
                androidx.preference.ListPreference.SimpleSummaryProvider
                    .getInstance()
            setOnPreferenceChangeListener { _, _ ->
                // Applied after the new value is stored.
                val app = requireContext().applicationContext
                view?.post {
                    af.shizuku.manager.utils.ShizukuIssues
                        .render(app)
                }
                true
            }
        }

        findPreference<TwoStatePreference>(KEY_LIVE_ACTIVITY_ENABLED)?.setOnPreferenceChangeListener { _, newValue ->
            val enable = newValue as? Boolean ?: return@setOnPreferenceChangeListener false
            val ctx = requireContext()
            if (!enable) {
                val svcIntent = Intent(ctx, ShizukuLiveService::class.java)
                ctx.stopService(svcIntent)
                LiveActivityNotificationManager.dismiss(ctx)
            }
            true
        }

        findPreference<TwoStatePreference>("adb_proxy_enabled")?.setOnPreferenceChangeListener { _, newValue ->
            if (newValue is Boolean) {
                val intent = Intent(context, AdbProxyService::class.java)
                if (newValue) context.startService(intent) else context.stopService(intent)
            }
            true
        }

        findPreference<androidx.preference.ListPreference>("adb_auth_timeout")?.apply {
            summaryProvider =
                androidx.preference.ListPreference.SimpleSummaryProvider
                    .getInstance()
            setOnPreferenceChangeListener { pref, newValue ->
                if (newValue == "never") {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.adb_auth_timeout_never_warning_title)
                        .setMessage(R.string.adb_auth_timeout_never_warning)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.adb_auth_timeout_never_confirm) { _, _ ->
                            (pref as androidx.preference.ListPreference).value = "never"
                            ShizukuSettings.syncAllPlusFeaturesToServer()
                        }.show()
                    false
                } else {
                    // Persist first (return true), then push to the server.
                    view?.post { ShizukuSettings.syncAllPlusFeaturesToServer() }
                    true
                }
            }
        }

        findPreference<TwoStatePreference>("on_device_adb_tcp")?.setOnPreferenceChangeListener { pref, newValue ->
            if (newValue is Boolean) {
                val appContext = requireContext().applicationContext
                lifecycleScope.launch(Dispatchers.IO) {
                    if (newValue) {
                        if (!AdbProxyService.enableAdbTcp()) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                                if (isAdded) {
                                    (pref as TwoStatePreference).isChecked = false
                                } else {
                                    ShizukuSettings
                                        .getPreferences()
                                        ?.edit()
                                        ?.putBoolean("on_device_adb_tcp", false)
                                        ?.apply()
                                }
                                Toast.makeText(appContext, R.string.tcp_mode_enable_failed, Toast.LENGTH_LONG).show()
                            }
                        }
                    } else {
                        AdbProxyService.disableAdbTcp()
                    }
                }
            }
            true
        }

        // A Plus row: it syncs the firewall to the server itself.
        findPreference<TwoStatePreference>("binder_firewall_enabled")?.setOnPreferenceChangeListener { _, newValue ->
            syncTrustedNetworksAvailability((newValue as? Boolean) == true)
            true
        }
        syncTrustedNetworksAvailability(findPreference<TwoStatePreference>("binder_firewall_enabled")?.isChecked == true)

        networkCategory.setChildAvailable(KEY_LEGACY_PAIRING, !EnvironmentUtils.isTelevision())

        syncModeVisibility()
    }

    /**
     * Wires the Wireless ADB card's restart-sensitive changes (TCP mode, port) through the same
     * restart / close-port prompts the individual rows used. Everything else the card writes
     * straight to prefs; TcpNetworkGuard picks those up via onSharedPreferenceChanged.
     */
    private fun setupWirelessAdbCard() {
        val context = requireContext()
        wirelessAdbPreference.apply {
            when {
                EnvironmentUtils.isTlsSupported() -> tcpModeAvailable = true
                EnvironmentUtils.isTelevision() -> {
                    tcpModeAvailable = true
                    tcpModeLocked = true
                }
                else -> tcpModeAvailable = false
            }
            onTcpModeChangeRequest = { enable, apply ->
                if (!enable && !ShizukuStateMachine.isRunning() && needsRestart(KEY_TCP_MODE, enable)) {
                    promptStopTcp(
                        onClosing = { setClosingPort(true) },
                        onFinished = { setClosingPort(false) },
                        applyChange = apply,
                    )
                } else {
                    maybePromptRestart(KEY_TCP_MODE, enable) {
                        apply()
                        if (enable) {
                            af.shizuku.manager.utils.AdaptiveRecommendationManager.maybeRecommendTcpNetworkGuard(context) {
                                reload()
                            }
                        }
                    }
                }
            }
            onPortChangeRequest = { port, randomized, apply ->
                maybePromptRestart(KEY_TCP_PORT, port ?: 5555, onCancel = { reload() }) {
                    apply()
                    if (randomized && port != null) {
                        SnackbarHelper.show(
                            context,
                            requireView(),
                            context.getString(R.string.snackbar_tcp_port_randomized, port),
                        )
                    }
                }
            }
            onInvalidPort = {
                SnackbarHelper.show(context, requireView(), context.getString(R.string.snackbar_invalid_port))
            }
        }
    }

    /**
     * Show/hide preferences that are only relevant to the current connection mode (#433).
     *
     * ADB-only: the Wireless ADB card and auto_reconnect_mdns (both under Wireless ADB) -- meaningless in root mode since root
     *   starts the server directly without a TCP/wireless ADB connection.
     *
     * When in root mode the "Network" and "Startup & Recovery" category headers gain an
     * explanatory summary so users understand why those options are absent.
     * Mode is refreshed on every onResume() so it updates if the user switches modes.
     */
    private fun syncModeVisibility() {
        val isRootMode =
            EnvironmentUtils.isRootAvailableNow() ||
                ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ROOT
        val isAdbMode = !isRootMode

        // Route through setChildAvailable so the category's expand/collapse cycle
        // does not restore preferences that should stay hidden in root mode.
        findPreference<Preference>("wireless_adb_card")?.setAvailable(tcpModeAvailable && !isRootMode)
        val mdnsSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        findPreference<Preference>(KEY_AUTO_RECONNECT_MDNS)?.setAvailable(isAdbMode && mdnsSupported)

        // Category summaries as mode indicators
        networkCategory.setCustomSummary(if (isRootMode) getString(R.string.settings_mode_indicator_root) else null)
        startupCategory.setCustomSummary(if (isRootMode) getString(R.string.settings_mode_indicator_root) else null)
    }

    private val assistantKeys =
        setOf(
            ShizukuSettings.Keys.KEY_HELPER_NOTIFICATIONS,
            ShizukuSettings.Keys.KEY_PROBLEMS_ON_HOME,
            ShizukuSettings.Keys.KEY_ADAPTIVE_RECOMMENDATIONS_ENABLED,
            ShizukuSettings.Keys.KEY_DOCTOR_ADAPTIVE_AUTO_HEAL,
            "diagnostics_enabled",
        )

    /** Shows the preset the switches add up to, or "Custom" (display only) once they've been set one by one. */
    private fun refreshAssistantLevel() {
        val pref = findPreference<androidx.preference.ListPreference>("assistant_level") ?: return
        val level =
            af.shizuku.manager.utils.AssistantLevel
                .current(ShizukuSettings.getPreferences())
        val isCustom = level == af.shizuku.manager.utils.AssistantLevel.CUSTOM
        pref.value = if (isCustom) null else level.value
        pref.summary = if (isCustom) getString(R.string.settings_assistant_level_custom) else pref.entry
    }

    override fun onResume() {
        super.onResume()
        findPreference<ConnectedButtonGroupPreference>(ShizukuSettings.Keys.KEY_PREFERRED_START_METHOD)?.let {
            it.summary = startMethodSummary(it.value)
        }
        refreshAssistantLevel()
        preferenceScreen.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
        WatchdogService.addRunningListener(watchdogRunningListener)
        syncModeVisibility()
        syncWatchdogPreference()
        af.shizuku.manager.utils.AdaptiveRecommendationManager
            .maybeRecommendBatterySaver(requireContext())
        // Pick up changes made outside the card (e.g. TcpNetworkGuard, quick settings tile).
        wirelessAdbPreference.reload()
    }

    override fun onPause() {
        WatchdogService.removeRunningListener(watchdogRunningListener)
        preferenceScreen.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        if (key in assistantKeys) refreshAssistantLevel()
        if (key == KEY_WATCHDOG) syncWatchdogPreference()
        if (key == NetworkTrust.KEY_MODE || key == NetworkTrust.KEY_AUTO_CLOSE || key == NetworkTrust.KEY_TRUSTED_SSIDS) {
            context?.let {
                TcpNetworkGuard.sync(it)
                TcpNetworkGuard.enforce(it)
            }
        }
    }

    /**
     * Trusted networks only tune the App connection firewall - hide them while it's off. A saved
     * list keeps the row: joining a trusted Wi-Fi turns the firewall off, and the list must stay
     * editable then.
     */
    private fun syncTrustedNetworksAvailability(firewallOn: Boolean) {
        findPreference<Preference>("automation_trusted_networks")
            ?.setAvailable(firewallOn || ShizukuSettings.getTrustedNetworks().isNotBlank())
    }

    /** The pinned start method. The summary follows the choice live, including why Automatic picks what it picks. */
    private fun setUpStartMethod() {
        val pref = findPreference<ConnectedButtonGroupPreference>(ShizukuSettings.Keys.KEY_PREFERRED_START_METHOD) ?: return
        pref.value = ShizukuSettings.getPreferredStartMethod()
        pref.summary = startMethodSummary(pref.value)
        pref.setOnPreferenceChangeListener { _, newValue ->
            val mode = newValue as String
            ShizukuSettings.setPreferredStartMethod(mode)
            pref.value = mode
            pref.summary = startMethodSummary(mode)
            false
        }
    }

    private fun startMethodSummary(value: String?): String {
        val context = requireContext()
        val available =
            af.shizuku.manager.home.StartAdaptiveViewHolder
                .availableMethods()
        val pinned = StartPlanner.preferenceOf(value)
        val lastUsed = StartPlanner.lastUsedOf(ShizukuSettings.getLastLaunchMode())
        val wadbSetUp = ShizukuSettings.getLastPort() > 0 || ShizukuSettings.getTcpMode()
        val plan = StartPlanner.plan(pinned, lastUsed, wadbSetUp, available)

        fun name(m: StartMethod) =
            af.shizuku.manager.home.StartAdaptiveViewHolder
                .nameOf(context, m)
        return when {
            pinned != null && plan.pinnedUnavailable ->
                context.getString(R.string.settings_start_method_summary_pinned_unavailable, name(pinned))
            pinned != null -> context.getString(R.string.settings_start_method_summary_pinned, name(pinned))
            plan.method == null -> context.getString(R.string.settings_start_method_summary_auto_none)
            plan.method != StartMethod.ROOT && StartMethod.ROOT !in available ->
                context.getString(
                    R.string.settings_start_method_summary_auto_reason,
                    name(plan.method),
                    context.getString(R.string.start_method_root_unavailable_lower),
                )
            else -> context.getString(R.string.settings_start_method_summary_auto, name(plan.method))
        }
    }

    /** On a phone whose USB mode stops the service, the restart just turned off was what hid it. */
    private fun warnIfUsbModeStopsService() {
        if (UsbModeGuard.knownConflict() == null) return
        SnackbarHelper.show(requireContext(), requireView(), getString(R.string.watchdog_off_usb_mode))
    }

    private fun syncWatchdogPreference() {
        val isOn = watchdogShownOn()
        watchdogPreference.isChecked = isOn
        if (isOn && !WatchdogService.isRunning()) {
            watchdogPreference.setSummary(R.string.settings_watchdog_not_running)
        } else {
            watchdogPreference.setSummary(R.string.settings_watchdog_summary)
        }
    }

    // A new install's Watchdog is on by default from its first server start; until then the
    // switch shows that default, and turning it off stores the choice.
    private fun watchdogShownOn(): Boolean =
        ShizukuSettings.getWatchdog() || ShizukuSettings.isWatchdogDefaultPending()
}
