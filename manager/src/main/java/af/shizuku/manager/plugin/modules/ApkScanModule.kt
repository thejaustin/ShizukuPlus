package af.shizuku.manager.plugin.modules

import af.shizuku.manager.R
import af.shizuku.manager.plugin.PlusFeatureModule
import af.shizuku.manager.settings.ApkScanModuleFragment
import af.shizuku.manager.settings.SettingsActivity
import android.content.Context
import android.content.Intent

/** Built-in module: virus scanning of apps asking for access (local check, VirusTotal, Pithus). */
object ApkScanModule : PlusFeatureModule {
    override val id: String = "apk_scan"
    override val titleRes: Int = R.string.module_apk_scan_title
    override val summaryRes: Int = R.string.module_apk_scan_summary
    override val iconRes: Int = R.drawable.ic_shield_24

    override fun launchIntent(context: Context): Intent =
        Intent(context, SettingsActivity::class.java)
            .putExtra(SettingsActivity.EXTRA_INITIAL_FRAGMENT, ApkScanModuleFragment::class.java.name)
}
