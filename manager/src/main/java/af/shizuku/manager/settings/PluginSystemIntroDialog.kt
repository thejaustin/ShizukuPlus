package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PluginManager
import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Feature-onboarding popup shown when users tap Crash Reporting / Sentry Plugin from About,
 * Advanced, or Developer Options while the plugin is not yet installed.
 *
 * Explains the privacy/tracker shift (zero Sentry SDK in base APK) and lets the user either
 * stay private, jump to Experimental Settings, or enable Experimental Modules & Plugins and
 * proceed directly into first-time Sentry plugin setup.
 */
object PluginSystemIntroDialog {
    fun openOrShowIntro(context: Context) {
        val installed = PluginManager.isSentryPluginInstalled(context)
        if (installed || (ShizukuSettings.isPluginIntroDismissed() && ShizukuSettings.isExperimentalModulesPluginsEnabled())) {
            SettingsActivity.openSentryPlugin(context)
            return
        }

        val pad = (24 * context.resources.displayMetrics.density).toInt()
        val messageView =
            TextView(context).apply {
                setText(R.string.plugin_intro_dialog_message)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            }
        val dontAskCheckbox =
            MaterialCheckBox(context).apply {
                setText(R.string.plugin_intro_dont_ask_again)
                isChecked = ShizukuSettings.isPluginIntroDismissed()
                setPadding(0, pad / 2, 0, 0)
            }
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(messageView)
                addView(dontAskCheckbox)
            }

        MaterialAlertDialogBuilder(context)
            .setIcon(R.drawable.ic_shield_24)
            .setTitle(R.string.plugin_intro_dialog_title)
            .setView(content)
            .setPositiveButton(R.string.plugin_intro_action_setup) { _, _ ->
                if (dontAskCheckbox.isChecked) ShizukuSettings.setPluginIntroDismissed(true)
                ShizukuSettings.setExperimentalModulesPluginsEnabled(true)
                SettingsActivity.openSentryPlugin(context)
            }.setNeutralButton(R.string.plugin_intro_action_experimental) { _, _ ->
                if (dontAskCheckbox.isChecked) ShizukuSettings.setPluginIntroDismissed(true)
                SettingsActivity.openExperimentalModules(context)
            }.setNegativeButton(R.string.plugin_intro_action_stay_private) { _, _ ->
                if (dontAskCheckbox.isChecked) ShizukuSettings.setPluginIntroDismissed(true)
                ShizukuSettings.setCrashReportingEnabled(false)
            }.show()
    }
}
