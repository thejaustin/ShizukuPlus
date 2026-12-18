package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PluginManager
import af.shizuku.manager.utils.SentryEventDeduper
import af.shizuku.telemetry.Telemetry
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Dedicated Sentry Crash Reporting Plugin screen.
 *
 * - When the plugin is NOT installed: displays privacy overview + one-tap Download & Install.
 * - When the plugin IS installed: displays Master switch, granular privacy/diagnostic toggles,
 *   and Developer Options tools (custom DSN, test event, scrubbed payload inspector, quota reset,
 *   uninstall).
 */
class SentryPluginSettingsFragment : BaseSettingsFragment() {
    private var isInstalling = false

    override fun getTitle(): CharSequence? = getString(R.string.sentry_plugin_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx)
        rebuildScreen()
    }

    override fun onResume() {
        super.onResume()
        rebuildScreen()
    }

    private fun rebuildScreen() = keepingScrollPosition { rebuildScreenContent() }

    private fun rebuildScreenContent() {
        val ctx = context ?: return
        val screen = preferenceScreen ?: return
        screen.removeAll()

        val installed = PluginManager.getInstalledPlugin(ctx, PluginManager.PLUGIN_ID_SENTRY)

        if (installed == null) {
            // Setup & Install state
            val setupCat =
                CollapsiblePreferenceCategory(ctx).apply {
                    key = "category_sentry_setup"
                    title = getString(R.string.sentry_plugin_setup_category)
                    setIcon(R.drawable.ic_shield_24)
                }
            screen.addPreference(setupCat)

            setupCat.addPreference(
                Preference(ctx).apply {
                    key = "sentry_setup_info"
                    title = getString(R.string.sentry_plugin_setup_info_title)
                    summary = getString(R.string.sentry_plugin_setup_info_summary)
                    setIcon(R.drawable.ic_info_24)
                    isSelectable = false
                },
            )

            setupCat.addPreference(
                Preference(ctx).apply {
                    key = "sentry_plugin_install_action"
                    title =
                        if (isInstalling) {
                            getString(R.string.sentry_plugin_installing)
                        } else {
                            getString(R.string.sentry_setup_step1_title)
                        }
                    summary = getString(R.string.sentry_plugin_install_summary)
                    setIcon(R.drawable.ic_install_24)
                    isEnabled = !isInstalling
                    setOnPreferenceClickListener {
                        installSentryPlugin()
                        true
                    }
                },
            )

            setupCat.addPreference(
                Preference(ctx).apply {
                    key = "sentry_setup_step2"
                    title = getString(R.string.sentry_setup_step2_title)
                    summary = getString(R.string.sentry_setup_step2_summary)
                    setIcon(R.drawable.ic_shield_24)
                    isEnabled = false
                },
            )

            setupCat.addPreference(
                Preference(ctx).apply {
                    key = "sentry_setup_step3"
                    title = getString(R.string.sentry_setup_step3_title)
                    summary = getString(R.string.sentry_setup_step3_summary)
                    setIcon(R.drawable.ic_integration_instructions_24)
                    setOnPreferenceClickListener {
                        SettingsActivity.openPlugins(ctx)
                        true
                    }
                },
            )
            return
        }

        // Installed state: Master toggle + Privacy & Diagnostics Toggles + Developer Tools
        val masterCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_sentry_master"
                title = "${installed.name} (v${installed.version})"
                setIcon(R.drawable.ic_bug_report_24)
            }
        screen.addPreference(masterCat)

        val masterEnabled = ShizukuSettings.isCrashReportingEnabled()
        masterCat.addPreference(
            GrayableIconSwitchPreference(ctx).apply {
                key = "sentry_plugin_master_switch"
                title = getString(R.string.sentry_plugin_master_title)
                summary = PluginsSettingsFragment.sentryStatusSummary(ctx)
                setIcon(R.drawable.ic_bug_report_24)
                isPersistent = false
                isChecked = masterEnabled
                setOnPreferenceChangeListener { _, newValue ->
                    val on = newValue == true
                    ShizukuSettings.setCrashReportingEnabled(on)
                    if (on) {
                        PluginManager.startSentryPlugin(ctx)
                    } else {
                        Telemetry.detach()
                    }
                    rebuildScreen()
                    true
                }
            },
        )

        val togglesCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_sentry_toggles"
                title = getString(R.string.sentry_plugin_category_toggles)
                setIcon(R.drawable.ic_shield_24)
            }
        screen.addPreference(togglesCat)

        fun addToggle(
            key: String,
            titleRes: Int,
            summaryRes: Int,
            iconRes: Int,
            checked: Boolean,
            onSave: (Boolean) -> Unit,
        ) {
            togglesCat.addPreference(
                GrayableIconSwitchPreference(ctx).apply {
                    this.key = key
                    setTitle(titleRes)
                    setSummary(summaryRes)
                    setIcon(iconRes)
                    isPersistent = false
                    isEnabled = masterEnabled
                    isChecked = checked
                    setOnPreferenceChangeListener { _, newValue ->
                        onSave(newValue == true)
                        if (ShizukuSettings.isCrashReportingEnabled()) {
                            PluginManager.reloadSentryPlugin(ctx)
                        }
                        true
                    }
                },
            )
        }

        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_NON_FATAL_ENABLED,
            titleRes = R.string.sentry_plugin_non_fatal_title,
            summaryRes = R.string.sentry_plugin_non_fatal_summary,
            iconRes = R.drawable.ic_warning_24,
            checked = ShizukuSettings.isSentryNonFatalEnabled(),
            onSave = ShizukuSettings::setSentryNonFatalEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_SESSION_TRACKING_ENABLED,
            titleRes = R.string.sentry_plugin_sessions_title,
            summaryRes = R.string.sentry_plugin_sessions_summary,
            iconRes = R.drawable.ic_history_24,
            checked = ShizukuSettings.isSentrySessionTrackingEnabled(),
            onSave = ShizukuSettings::setSentrySessionTrackingEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_BREADCRUMBS_ENABLED,
            titleRes = R.string.sentry_plugin_breadcrumbs_title,
            summaryRes = R.string.sentry_plugin_breadcrumbs_summary,
            iconRes = R.drawable.ic_article_24,
            checked = ShizukuSettings.isSentryBreadcrumbsEnabled(),
            onSave = ShizukuSettings::setSentryBreadcrumbsEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_ANR_ENABLED,
            titleRes = R.string.sentry_plugin_anr_title,
            summaryRes = R.string.sentry_plugin_anr_summary,
            iconRes = R.drawable.ic_medical_services_24,
            checked = ShizukuSettings.isSentryAnrEnabled(),
            onSave = ShizukuSettings::setSentryAnrEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_NDK_ENABLED,
            titleRes = R.string.sentry_plugin_ndk_title,
            summaryRes = R.string.sentry_plugin_ndk_summary,
            iconRes = R.drawable.ic_code_24,
            checked = ShizukuSettings.isSentryNdkEnabled(),
            onSave = ShizukuSettings::setSentryNdkEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_DEVICE_TAGS_ENABLED,
            titleRes = R.string.sentry_plugin_device_tags_title,
            summaryRes = R.string.sentry_plugin_device_tags_summary,
            iconRes = R.drawable.ic_settings_suggest_24,
            checked = ShizukuSettings.isSentryDeviceTagsEnabled(),
            onSave = ShizukuSettings::setSentryDeviceTagsEnabled,
        )
        addToggle(
            key = ShizukuSettings.Keys.KEY_SENTRY_WIFI_ONLY_ENABLED,
            titleRes = R.string.sentry_plugin_wifi_only_title,
            summaryRes = R.string.sentry_plugin_wifi_only_summary,
            iconRes = R.drawable.ic_wifi_24,
            checked = ShizukuSettings.isSentryWifiOnlyEnabled(),
            onSave = ShizukuSettings::setSentryWifiOnlyEnabled,
        )

        // Developer Tools
        val devCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_sentry_dev_tools"
                title = getString(R.string.sentry_plugin_category_dev)
                setIcon(R.drawable.ic_code_24)
            }
        screen.addPreference(devCat)

        val currentDsn = ShizukuSettings.getSentryCustomDsn()
        devCat.addPreference(
            Preference(ctx).apply {
                key = "sentry_custom_dsn"
                title = getString(R.string.sentry_plugin_custom_dsn_title)
                summary = currentDsn.ifBlank { getString(R.string.sentry_plugin_custom_dsn_summary_default) }
                setIcon(R.drawable.ic_lan_24)
                setOnPreferenceClickListener {
                    promptCustomDsn()
                    true
                }
            },
        )

        devCat.addPreference(
            Preference(ctx).apply {
                key = "sentry_send_test_event"
                title = getString(R.string.sentry_plugin_test_event_title)
                summary = getString(R.string.sentry_plugin_test_event_summary)
                setIcon(R.drawable.ic_bug_report_24)
                isEnabled = masterEnabled
                setOnPreferenceClickListener {
                    val eventId = Telemetry.sendTestEvent()
                    if (eventId != null) {
                        Toast
                            .makeText(ctx, getString(R.string.sentry_plugin_test_event_sent, eventId), Toast.LENGTH_LONG)
                            .show()
                    } else {
                        Toast
                            .makeText(ctx, R.string.sentry_plugin_test_event_failed, Toast.LENGTH_LONG)
                            .show()
                    }
                    true
                }
            },
        )

        devCat.addPreference(
            Preference(ctx).apply {
                key = "sentry_inspect_payload"
                title = getString(R.string.sentry_plugin_inspect_payload_title)
                summary = getString(R.string.sentry_plugin_inspect_payload_summary)
                setIcon(R.drawable.ic_article_24)
                setOnPreferenceClickListener {
                    val payload =
                        Telemetry.getLastScrubbedPayload()
                            ?: getString(R.string.sentry_plugin_inspect_payload_empty)
                    showDialog(
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.sentry_plugin_inspect_payload_title)
                            .setMessage(payload)
                            .setPositiveButton(android.R.string.ok, null),
                    )
                    true
                }
            },
        )

        devCat.addPreference(
            Preference(ctx).apply {
                key = "sentry_reset_quota"
                title = getString(R.string.sentry_plugin_reset_quota_title)
                summary = getString(R.string.sentry_plugin_reset_quota_summary)
                setIcon(R.drawable.ic_refresh_24)
                setOnPreferenceClickListener {
                    ShizukuSettings.setSentryLimitReached(false)
                    SentryEventDeduper.resetAll()
                    if (ShizukuSettings.isCrashReportingEnabled()) {
                        PluginManager.reloadSentryPlugin(ctx)
                    }
                    Toast.makeText(ctx, R.string.sentry_plugin_reset_quota_done, Toast.LENGTH_SHORT).show()
                    rebuildScreen()
                    true
                }
            },
        )

        devCat.addPreference(
            Preference(ctx).apply {
                key = "sentry_uninstall_plugin"
                title = getString(R.string.sentry_plugin_uninstall_title)
                summary = getString(R.string.sentry_plugin_uninstall_summary)
                setIcon(R.drawable.ic_delete_24)
                setOnPreferenceClickListener {
                    showDialog(
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.sentry_plugin_uninstall_title)
                            .setMessage(R.string.sentry_plugin_uninstall_confirm)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                PluginManager.uninstallPlugin(ctx, PluginManager.PLUGIN_ID_SENTRY)
                                Toast.makeText(ctx, R.string.sentry_plugin_uninstalled, Toast.LENGTH_SHORT).show()
                                rebuildScreen()
                            }.setNegativeButton(android.R.string.cancel, null),
                    )
                    true
                }
            },
        )
    }

    private fun installSentryPlugin() {
        val ctx = context ?: return
        isInstalling = true
        rebuildScreen()
        viewLifecycleOwner.lifecycleScope.launch {
            val manifests = PluginManager.fetchAvailablePlugins(ctx)
            val sentryDesc = manifests.firstOrNull { it.id == PluginManager.PLUGIN_ID_SENTRY }
            if (sentryDesc == null) {
                isInstalling = false
                if (!isAdded) return@launch
                Toast
                    .makeText(ctx, getString(R.string.sentry_plugin_install_failed, "Sentry plugin not found in repository"), Toast.LENGTH_LONG)
                    .show()
                rebuildScreen()
                return@launch
            }
            when (val res = PluginManager.installPlugin(ctx, sentryDesc)) {
                is PluginManager.InstallResult.Success -> {
                    ShizukuSettings.setCrashReportingEnabled(true)
                    PluginManager.startSentryPlugin(ctx)
                    isInstalling = false
                    if (!isAdded) return@launch
                    Toast.makeText(ctx, R.string.sentry_plugin_install_success, Toast.LENGTH_SHORT).show()
                    rebuildScreen()
                }
                is PluginManager.InstallResult.Failure -> {
                    isInstalling = false
                    if (!isAdded) return@launch
                    Toast
                        .makeText(ctx, getString(R.string.sentry_plugin_install_failed, res.reason), Toast.LENGTH_LONG)
                        .show()
                    rebuildScreen()
                }
            }
        }
    }

    private fun promptCustomDsn() {
        val ctx = context ?: return
        val input =
            EditText(ctx).apply {
                hint = getString(R.string.sentry_plugin_custom_dsn_hint)
                setText(ShizukuSettings.getSentryCustomDsn())
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
            }
        val pad = (24 * resources.displayMetrics.density).toInt()
        val container =
            FrameLayout(ctx).apply {
                setPadding(pad, pad / 2, pad, 0)
                addView(input)
            }
        showDialog(
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.sentry_plugin_custom_dsn_title)
                .setView(container)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    ShizukuSettings.setSentryCustomDsn(input.text?.toString().orEmpty())
                    if (ShizukuSettings.isCrashReportingEnabled()) {
                        PluginManager.reloadSentryPlugin(ctx)
                    }
                    rebuildScreen()
                }.setNegativeButton(android.R.string.cancel, null),
        )
    }
}
