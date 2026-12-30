package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ShizukuSettings.Keys.KEY_COMPANION_FALLBACK
import af.shizuku.manager.database.RootCompatHelper
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.StockShizukuCompat
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Root Integration Settings
 *
 * Provides SU Bridge and ADB proxy features to integrate root access
 * with apps that don't natively support Shizuku.
 */
class RootIntegrationSettingsFragment : BaseSettingsFragment() {
    override fun getTitle(): CharSequence? = getString(R.string.settings_main_nav_root_compat_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_root_integration, rootKey)
        val context = requireContext()

        // Sync current su_bridge state to server on fragment open
        ShizukuSettings.syncAllPlusFeaturesToServer()

        val bootloaderUnlocked = isBootloaderUnlocked()
        val bootloaderCategory = findPreference<androidx.preference.PreferenceGroup>("category_unlocked_bootloader")
        if (bootloaderCategory != null) {
            bootloaderCategory.isVisible = bootloaderUnlocked
            if (!bootloaderUnlocked) {
                // Optionally remove it completely
                preferenceScreen.removePreference(bootloaderCategory)
            }
        }

        // These four only pretend to apps that something worked, so they are for developers.
        hideUnlessUsed(
            listOf(
                "overlay_fs_proxy_enabled",
                "root_kernel_ghosting_enabled",
                "root_partition_ghosting_enabled",
                "root_power_ghosting_enabled",
            ),
        )

        findPreference<TwoStatePreference>(KEY_COMPANION_FALLBACK)?.apply {
            isChecked = ShizukuSettings.isCompanionFallbackEnabled()
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue is Boolean) ShizukuSettings.setCompanionFallbackEnabled(newValue)
                true
            }
        }
        findPreference<CollapsiblePreferenceCategory>("category_stock_shizuku_compat")
            ?.setChildAvailable("launch_stock_shizuku", StockShizukuCompat.isInstalled(requireContext()))
        findPreference<Preference>("launch_stock_shizuku")?.setOnPreferenceClickListener {
            StockShizukuCompat.launch(it.context)
            true
        }

        findPreference<TwoStatePreference>("samsung_system_uid_escalation_enabled")?.let { pref ->
            // Only show on Samsung OneUI 1–6; OneUI 7+ patched the system-UID elevation path.
            val samsungSupported = EnvironmentUtils.isSamsung() && EnvironmentUtils.getOneUiVersion() in 1..6
            setChildAvailable(pref, samsungSupported)
            if (samsungSupported) {
                pref.setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as? Boolean ?: false
                    if (enabled) {
                        val ctx = context ?: return@setOnPreferenceChangeListener false
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.settings_samsung_uid_escalation)
                            .setMessage(R.string.settings_samsung_uid_escalation_summary)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                preferenceManager.sharedPreferences
                                    ?.edit()
                                    ?.putBoolean("samsung_system_uid_escalation_enabled", true)
                                    ?.apply()
                                ShizukuSettings.syncAllPlusFeaturesToServer()
                            }.setNegativeButton(android.R.string.cancel, null)
                            .show()
                        false
                    } else {
                        preferenceManager.sharedPreferences
                            ?.edit()
                            ?.putBoolean("samsung_system_uid_escalation_enabled", false)
                            ?.apply()
                        ShizukuSettings.syncAllPlusFeaturesToServer()
                        true
                    }
                }
            }
        }

        findPreference<TwoStatePreference>("su_bridge_enabled")?.setOnPreferenceChangeListener { pref, newValue ->
            if (newValue is Boolean) {
                if (newValue) {
                    val ctx = context ?: return@setOnPreferenceChangeListener false
                    com.google.android.material.dialog
                        .MaterialAlertDialogBuilder(ctx)
                        .setTitle(R.string.su_bridge_warning_wallet_title)
                        .setMessage(R.string.su_bridge_warning_wallet_message)
                        .setPositiveButton(R.string.action_continue) { _, _ ->
                            preferenceManager.sharedPreferences
                                ?.edit()
                                ?.putBoolean("su_bridge_enabled", true)
                                ?.apply()
                            (pref as? TwoStatePreference)?.isChecked = true
                            ShizukuSettings.syncAllPlusFeaturesToServer()
                            val appCtx = context?.applicationContext ?: return@setPositiveButton
                            lifecycleScope.launch(Dispatchers.IO) {
                                RootCompatHelper.deployBridgeToTmp(appCtx)
                            }
                        }.setNegativeButton(android.R.string.cancel, null)
                        .show()
                    return@setOnPreferenceChangeListener false
                } else {
                    preferenceManager.sharedPreferences
                        ?.edit()
                        ?.putBoolean("su_bridge_enabled", false)
                        ?.apply()
                    ShizukuSettings.syncAllPlusFeaturesToServer()
                    val appCtx = context?.applicationContext
                    lifecycleScope.launch(Dispatchers.IO) {
                        if (appCtx != null) {
                            RootCompatHelper.cleanupBridgeFromTmp(appCtx)
                        }
                    }
                    return@setOnPreferenceChangeListener true
                }
            }
            true
        }

        // Root modules are Plus rows, which sync themselves once saved. Two of them confirm first:
        // flashing OTAs, and Magisk mocking (it can break wallet apps, like the SU bridge).
        mapOf(
            "bootloader_flash_ota_enabled" to (R.string.ota_flash_danger_title to R.string.ota_flash_danger_message_v2),
            "root_magisk_mocking_enabled" to (R.string.su_bridge_warning_wallet_title to R.string.su_bridge_warning_wallet_message),
        ).forEach { (key, texts) ->
            val pref = findPreference<TwoStatePreference>(key)
            pref?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue != true) return@setOnPreferenceChangeListener true
                val ctx = context ?: return@setOnPreferenceChangeListener false
                com.google.android.material.dialog
                    .MaterialAlertDialogBuilder(ctx)
                    .setTitle(texts.first)
                    .setMessage(texts.second)
                    .setPositiveButton(
                        if (key == "bootloader_flash_ota_enabled") R.string.ota_flash_danger_confirm else R.string.action_continue,
                    ) { _, _ -> pref.isChecked = true }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                false
            }
        }

        setUpMockingGroup()

        findPreference<Preference>("root_compatibility_hub")?.setOnPreferenceClickListener {
            startActivity(Intent(context, RootCompatibilityActivity::class.java))
            true
        }

        // Preset SU Path Picker helper
        val suPathPref = findPreference<androidx.preference.EditTextPreference>("custom_su_path")
        suPathPref?.setOnPreferenceChangeListener { _, newValue ->
            val path = (newValue as? String).orEmpty().trim()
            // Empty = reset to default (always valid). Non-empty must be an absolute path
            // using only safe characters to prevent shell metacharacter injection.
            if (path.isNotEmpty() && !path.matches(Regex("^/[a-zA-Z0-9_./\\-]+$"))) {
                Toast
                    .makeText(
                        context,
                        getString(R.string.su_path_invalid),
                        Toast.LENGTH_LONG,
                    ).show()
                return@setOnPreferenceChangeListener false
            }
            ShizukuSettings.syncAllPlusFeaturesToServer()
            true
        }
        suPathPref?.setOnPreferenceClickListener {
            val presets =
                arrayOf(
                    getString(R.string.su_path_preset_default),
                    "/system/bin/su (Standard AOSP)",
                    "/system/xbin/su (SuperSU Legacy)",
                    "/sbin/su (Magisk/Custom ROMs)",
                    "/data/adb/ksu/bin/su (KernelSU)",
                    "/data/adb/ap/bin/su (APatch)",
                    getString(R.string.su_path_preset_custom),
                )
            val presetValues =
                arrayOf(
                    "",
                    "/system/bin/su",
                    "/system/xbin/su",
                    "/sbin/su",
                    "/data/adb/ksu/bin/su",
                    "/data/adb/ap/bin/su",
                    "custom",
                )

            com.google.android.material.dialog
                .MaterialAlertDialogBuilder(context)
                .setTitle(R.string.su_path_preset_dialog_title)
                .setItems(presets) { _, which ->
                    val chosen = presetValues[which]
                    if (chosen == "custom") {
                        // Let the default EditTextDialog handle custom text entry
                        (this@RootIntegrationSettingsFragment).onDisplayPreferenceDialog(suPathPref)
                    } else {
                        // Setting .text programmatically does NOT fire the change listener,
                        // so push the new path to the server explicitly.
                        suPathPref.text = chosen
                        ShizukuSettings.syncAllPlusFeaturesToServer()
                        notifyUser(context?.getString(R.string.su_path_preset_applied, presets[which]))
                    }
                }.show()
            true // Intercept click to show presets dialog first
        }
    }

    override fun onResume() {
        super.onResume()
        applyModeConstraints()
        applyInterceptorDependency()
    }

    private val summariesBeforeGrey = mutableMapOf<String, CharSequence?>()

    /**
     * The su bridge and the root mocking rows only work while Shell accelerator (Advanced,
     * shell_interceptor_enabled) is on, which was invisible from here. While it is off, grey the
     * rows, say why, and show a row that opens that switch.
     */
    private fun applyInterceptorDependency() {
        val interceptorOn = ShizukuSettings.isShellInterceptorEnabled()
        val gated =
            listOf(
                "su_bridge_enabled",
                "custom_su_path",
                "root_mocking_group",
                "root_iptables_mocking_enabled",
                "root_magisk_mocking_enabled",
                "root_busybox_mocking_enabled",
            )
        for (key in gated) {
            val pref = findPreference<Preference>(key) ?: continue
            if (interceptorOn) {
                pref.isEnabled = true
                if (summariesBeforeGrey.containsKey(key)) pref.summary = summariesBeforeGrey.remove(key)
            } else {
                if (!summariesBeforeGrey.containsKey(key)) summariesBeforeGrey[key] = pref.summary
                pref.isEnabled = false
                pref.setSummary(R.string.settings_needs_interceptor_row_summary)
            }
        }
        for (key in listOf("interceptor_notice_su", "interceptor_notice_mock")) {
            val notice = findPreference<Preference>(key) ?: continue
            setChildAvailable(notice, !interceptorOn)
            notice.setOnPreferenceClickListener {
                startActivity(
                    Intent(it.context, SettingsActivity::class.java)
                        .putExtra("highlight_key", ShizukuSettings.Keys.KEY_SHELL_INTERCEPTOR_ENABLED),
                )
                true
            }
        }
    }

    /** Expressive controls preview: iptables, Magisk and BusyBox mocking as one multi-select group (Magisk's Wallet warning etc. stay on the real rows). */
    private fun setUpMockingGroup() =
        bindToggleGroup(
            groupKey = "root_mocking_group",
            categoryKey = "category_ghost_bridge",
            rowKeys = listOf("root_iptables_mocking_enabled", "root_magisk_mocking_enabled", "root_busybox_mocking_enabled"),
            labels =
                listOf(
                    getString(R.string.settings_root_mocking_group_iptables),
                    getString(R.string.settings_root_mocking_group_magisk),
                    getString(R.string.settings_root_mocking_group_busybox),
                ),
        )

    /**
     * In ADB mode (uid 2000) the bootloader integration needs an unlocked bootloader, so it's
     * greyed out on a locked one. Every other category works in any mode. The uid is a binder
     * call, so it's read off the main thread.
     */
    private fun applyModeConstraints() {
        viewLifecycleOwnerLiveData.value?.lifecycleScope?.launch {
            val adbMode = withContext(Dispatchers.IO) { runCatching { Shizuku.getUid() }.getOrDefault(-1) == 2000 }
            if (adbMode) {
                findPreference<PreferenceGroup>("category_unlocked_bootloader")?.isEnabled = isBootloaderUnlocked()
            }
        }
    }

    private fun setChildAvailable(
        pref: Preference,
        available: Boolean,
    ) {
        val key = pref.key ?: return
        (pref.parent as? CollapsiblePreferenceCategory)?.setChildAvailable(key, available)
            ?: run { pref.isVisible = available }
    }

    companion object {
        fun isBootloaderUnlocked(): Boolean {
            fun readProp(key: String): String? =
                try {
                    Class
                        .forName("android.os.SystemProperties")
                        .getMethod("get", String::class.java, String::class.java)
                        .invoke(null, key, "") as? String
                } catch (_: Exception) {
                    null
                }
            return readProp("ro.boot.flash.locked") == "0" ||
                readProp("ro.boot.verifiedbootstate") == "orange"
        }
    }
}
