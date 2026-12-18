package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PluginDescriptor
import af.shizuku.manager.plugin.PluginInstallState
import af.shizuku.manager.plugin.PluginManager
import af.shizuku.manager.plugin.PluginRuntime
import af.shizuku.manager.plugin.PlusFeatureRegistry
import af.shizuku.manager.widget.FloatingNavBar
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
 * Modules & Plugins Hub.
 *
 * Accessible as a top-level Settings entry, a Floating Nav Bar tab, and/or a Home screen card
 * (users can choose any combination in the Visibility & Placement section).
 */
class PluginsSettingsFragment : BaseSettingsFragment() {
    private var discoveredFromRepos: List<PluginDescriptor> = emptyList()

    override fun getTitle(): CharSequence? = getString(R.string.settings_plugins_title)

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

        // 1. Optional Downloadable Plugins (Sentry + any repo-discovered plugins)
        val optionalCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_plugins_optional"
                title = getString(R.string.plugins_category_optional)
                setIcon(R.drawable.ic_integration_instructions_24)
            }
        screen.addPreference(optionalCat)

        optionalCat.addPreference(
            Preference(ctx).apply {
                key = "plugin_sentry_entry"
                title = getString(R.string.sentry_plugin_title)
                summary = sentryStatusSummary(ctx)
                setIcon(R.drawable.ic_bug_report_24)
                fragment = SentryPluginSettingsFragment::class.java.name
            },
        )

        // Show additional community / repo-discovered plugins (`.spp` or `.sjs`)
        discoveredFromRepos
            .filterNot { it.id == PluginManager.PLUGIN_ID_SENTRY }
            .forEach { desc ->
                val runtimeLabel =
                    if (desc.runtime == PluginRuntime.DEX) {
                        getString(R.string.plugins_runtime_dex_official)
                    } else {
                        getString(R.string.plugins_runtime_js_community)
                    }
                optionalCat.addPreference(
                    Preference(ctx).apply {
                        key = "plugin_remote_${desc.id}"
                        title = desc.name
                        summary = "${desc.summary.ifBlank { desc.id }} · $runtimeLabel · v${desc.version}"
                        setIcon(R.drawable.ic_code_24)
                        setOnPreferenceClickListener {
                            if (desc.runtime == PluginRuntime.JS) {
                                Toast.makeText(ctx, R.string.plugins_js_runtime_preview, Toast.LENGTH_LONG).show()
                            } else {
                                confirmInstallCommunityPlugin(desc)
                            }
                            true
                        }
                    },
                )
            }

        optionalCat.addPreference(
            Preference(ctx).apply {
                key = "plugins_refresh_repos"
                title = getString(R.string.plugins_refresh_title)
                summary = getString(R.string.plugins_refresh_summary)
                setIcon(R.drawable.ic_refresh_24)
                setOnPreferenceClickListener {
                    refreshRepositories()
                    true
                }
            },
        )

        // 2. Built-in Plus Modules (PlusFeatureRegistry)
        val builtInModules = PlusFeatureRegistry.all().filter { it.isAvailable() }
        if (builtInModules.isNotEmpty()) {
            val builtInCat =
                CollapsiblePreferenceCategory(ctx).apply {
                    key = "category_plugins_builtin"
                    title = getString(R.string.plugins_category_builtin)
                    setIcon(R.drawable.ic_code_24)
                }
            screen.addPreference(builtInCat)
            builtInModules.forEach { module ->
                builtInCat.addPreference(
                    Preference(ctx).apply {
                        key = "builtin_module_${module.id}"
                        setTitle(module.titleRes)
                        setSummary(module.summaryRes)
                        setIcon(module.iconRes)
                        setOnPreferenceClickListener {
                            startActivity(module.launchIntent(ctx))
                            true
                        }
                    },
                )
            }
        }

        // 3. Visibility & Placement (Settings row, Nav Bar tab, Home screen card — independent)
        val placementCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_plugins_placement"
                title = getString(R.string.plugins_category_placement)
                setIcon(R.drawable.ic_settings_suggest_24)
            }
        screen.addPreference(placementCat)

        placementCat.addPreference(
            GrayableIconSwitchPreference(ctx).apply {
                key = ShizukuSettings.Keys.KEY_SHOW_PLUGINS_IN_SETTINGS
                title = getString(R.string.plugins_placement_settings_title)
                summary = getString(R.string.plugins_placement_settings_summary)
                setIcon(R.drawable.ic_settings_outline_24)
                isPersistent = false
                isChecked = ShizukuSettings.isShowPluginsInSettings()
                setOnPreferenceChangeListener { _, newValue ->
                    ShizukuSettings.setShowPluginsInSettings(newValue == true)
                    true
                }
            },
        )

        placementCat.addPreference(
            GrayableIconSwitchPreference(ctx).apply {
                key = "plugins_placement_navbar"
                title = getString(R.string.plugins_placement_navbar_title)
                summary = getString(R.string.plugins_placement_navbar_summary)
                setIcon(R.drawable.ic_integration_instructions_24)
                isPersistent = false
                isChecked = FloatingNavBar.getActiveTabs().any { it.key == "plugins" }
                setOnPreferenceChangeListener { _, newValue ->
                    val wantOn = newValue == true
                    val currentKeys = FloatingNavBar.getActiveTabs().map { it.key }.toMutableList()
                    if (wantOn) {
                        if ("plugins" !in currentKeys) {
                            if (currentKeys.size >= 5) {
                                Toast.makeText(ctx, R.string.plugins_placement_navbar_full, Toast.LENGTH_LONG).show()
                                return@setOnPreferenceChangeListener false
                            }
                            // Insert before Settings when present, otherwise append
                            val settingsIdx = currentKeys.indexOf("settings")
                            if (settingsIdx >= 0) currentKeys.add(settingsIdx, "plugins") else currentKeys.add("plugins")
                            FloatingNavBar.setActiveTabOrder(currentKeys)
                        }
                    } else {
                        if (currentKeys.remove("plugins") && currentKeys.size >= 2) {
                            FloatingNavBar.setActiveTabOrder(currentKeys)
                        }
                    }
                    true
                }
            },
        )

        placementCat.addPreference(
            GrayableIconSwitchPreference(ctx).apply {
                key = ShizukuSettings.Keys.KEY_SHOW_PLUGINS_HOME_CARD
                title = getString(R.string.plugins_placement_home_title)
                summary = getString(R.string.plugins_placement_home_summary)
                setIcon(R.drawable.ic_nav_home_24)
                isPersistent = false
                isChecked = ShizukuSettings.isShowPluginsHomeCard()
                setOnPreferenceChangeListener { _, newValue ->
                    ShizukuSettings.setShowPluginsHomeCard(newValue == true)
                    true
                }
            },
        )

        // 4. Plugin Repositories (Official + Custom HTTPS URLs for Morphe/Grayjay-style repos)
        val reposCat =
            CollapsiblePreferenceCategory(ctx).apply {
                key = "category_plugins_repos"
                title = getString(R.string.plugins_category_repos)
                setIcon(R.drawable.ic_lan_24)
            }
        screen.addPreference(reposCat)

        reposCat.addPreference(
            Preference(ctx).apply {
                key = "plugins_repo_official"
                title = getString(R.string.plugins_repo_official_title)
                summary = PluginManager.getOfficialRepoUrl()
                setIcon(R.drawable.ic_shield_24)
                isSelectable = false
            },
        )

        PluginManager.getCustomRepoUrls(ctx).forEach { repoUrl ->
            reposCat.addPreference(
                Preference(ctx).apply {
                    key = "plugins_repo_custom_${repoUrl.hashCode()}"
                    title = repoUrl
                    setIcon(R.drawable.ic_delete_24)
                    setOnPreferenceClickListener {
                        showDialog(
                            MaterialAlertDialogBuilder(ctx)
                                .setMessage(getString(R.string.plugins_repo_remove_confirm, repoUrl))
                                .setPositiveButton(android.R.string.ok) { _, _ ->
                                    PluginManager.removeCustomRepoUrl(ctx, repoUrl)
                                    rebuildScreen()
                                }.setNegativeButton(android.R.string.cancel, null),
                        )
                        true
                    }
                },
            )
        }

        reposCat.addPreference(
            Preference(ctx).apply {
                key = "plugins_repo_add"
                title = getString(R.string.plugins_repo_add_title)
                summary = getString(R.string.plugins_repo_add_summary)
                setIcon(R.drawable.ic_code_24)
                setOnPreferenceClickListener {
                    promptAddCustomRepo()
                    true
                }
            },
        )
    }

    private fun refreshRepositories() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val found = PluginManager.fetchAvailablePlugins(ctx)
            discoveredFromRepos = found
            if (!isAdded) return@launch
            Toast
                .makeText(ctx, getString(R.string.plugins_refresh_done, found.size), Toast.LENGTH_SHORT)
                .show()
            rebuildScreen()
        }
    }

    private fun promptAddCustomRepo() {
        val ctx = context ?: return
        val input =
            EditText(ctx).apply {
                hint = getString(R.string.plugins_repo_add_hint)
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
                .setTitle(R.string.plugins_repo_add_title)
                .setView(container)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val url = input.text?.toString().orEmpty()
                    if (!PluginManager.addCustomRepoUrl(ctx, url)) {
                        Toast.makeText(ctx, R.string.plugins_repo_invalid_url, Toast.LENGTH_LONG).show()
                    } else {
                        rebuildScreen()
                    }
                }.setNegativeButton(android.R.string.cancel, null),
        )
    }

    private fun confirmInstallCommunityPlugin(desc: PluginDescriptor) {
        val ctx = context ?: return
        showDialog(
            MaterialAlertDialogBuilder(ctx)
                .setTitle(desc.name)
                .setMessage("${desc.summary}\n\nVersion: ${desc.version}\nSource: ${desc.repoUrl}")
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        when (val res = PluginManager.installPlugin(ctx, desc)) {
                            is PluginManager.InstallResult.Success -> {
                                Toast.makeText(ctx, "${desc.name} installed", Toast.LENGTH_SHORT).show()
                                rebuildScreen()
                            }
                            is PluginManager.InstallResult.Failure -> {
                                Toast
                                    .makeText(ctx, getString(R.string.sentry_plugin_install_failed, res.reason), Toast.LENGTH_LONG)
                                    .show()
                            }
                        }
                    }
                }.setNegativeButton(android.R.string.cancel, null),
        )
    }

    companion object {
        fun sentryStatusSummary(ctx: android.content.Context): String =
            when (PluginManager.getSentryInstallState(ctx)) {
                PluginInstallState.NOT_INSTALLED -> ctx.getString(R.string.sentry_plugin_status_not_installed)
                PluginInstallState.INSTALLED_DISABLED -> ctx.getString(R.string.sentry_plugin_status_disabled)
                PluginInstallState.ACTIVE -> ctx.getString(R.string.sentry_plugin_status_active)
                PluginInstallState.QUOTA_REACHED -> ctx.getString(R.string.sentry_plugin_status_quota)
                PluginInstallState.LOAD_FAILED -> {
                    val err = PluginManager.getLastLoadError(ctx, PluginManager.PLUGIN_ID_SENTRY)
                    err ?: ctx.getString(R.string.sentry_plugin_status_error)
                }
            }
    }
}
