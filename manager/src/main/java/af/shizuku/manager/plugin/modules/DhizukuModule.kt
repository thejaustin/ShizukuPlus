package af.shizuku.manager.plugin.modules

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PlusFeatureModule
import af.shizuku.manager.settings.DhizukuModuleFragment
import af.shizuku.manager.settings.SettingsActivity
import android.content.Context
import android.content.Intent

/** Built-in module: Dhizuku mode, Device Owner setup and the device-owner tools. */
object DhizukuModule : PlusFeatureModule {
    override val id: String = "dhizuku"
    override val titleRes: Int = R.string.module_dhizuku_title
    override val summaryRes: Int = R.string.module_dhizuku_summary
    override val iconRes: Int = R.drawable.ic_admin_panel_settings_24

    override fun isOn(context: Context): Boolean = ShizukuSettings.isDhizukuModeEnabled()

    override fun launchIntent(context: Context): Intent =
        Intent(context, SettingsActivity::class.java)
            .putExtra(SettingsActivity.EXTRA_INITIAL_FRAGMENT, DhizukuModuleFragment::class.java.name)
}
