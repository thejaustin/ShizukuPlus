package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.content.SharedPreferences
import android.os.Bundle

/**
 * APK virus scanning built-in module (Modules & Plugins): the local check, the VirusTotal and
 * Pithus lookups and their API key rows. They used to sit in Startup & behavior; the keys and
 * defaults are unchanged and RequestPermissionActivity still reads the same prefs.
 */
class ApkScanModuleFragment :
    BaseSettingsFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener {
    override fun getTitle(): CharSequence? = getString(R.string.module_apk_scan_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_module_apk_scan, rootKey)

        // Attached once everything is in place so nothing replaces the change listeners (the API
        // key veto).
        VerifiedInstallPrefs.attach(this)
        bindToggleGroup(
            groupKey = "verify_apk_group",
            categoryKey = "category_module_apk_scan",
            rowKeys = listOf("verify_apk_local", "verify_apk_virustotal", "verify_apk_pithus"),
            labels =
                listOf(
                    getString(R.string.settings_verify_group_local),
                    getString(R.string.settings_verify_group_virustotal),
                    getString(R.string.settings_verify_group_pithus),
                ),
        )
    }

    override fun onResume() {
        super.onResume()
        preferenceScreen.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
        VerifiedInstallPrefs.refresh(this)
    }

    override fun onPause() {
        preferenceScreen.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        if (key in VerifiedInstallPrefs.WATCHED_KEYS) VerifiedInstallPrefs.refresh(this)
    }
}
