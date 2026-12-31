package af.shizuku.manager.settings

import af.shizuku.manager.ShizukuSettings
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.TwoStatePreference

/** Switches that do nothing useful yet or only pretend to apps that something worked. */
internal val DEVELOPER_ROWS =
    setOf(
        "avf_manager_enabled",
        "usb_phone_switch_notify",
        "software_keystore_fallback_enabled",
        "overlay_fs_proxy_enabled",
        "root_kernel_ghosting_enabled",
        "root_partition_ghosting_enabled",
        "root_power_ghosting_enabled",
        "continuity_bridge_enabled",
    )

/**
 * Keeps switches that can't help most people out of the way: a row is shown when Developer
 * options are unlocked, or when its switch is already on. A switch that is on is never hidden,
 * so whoever turned it on can still turn it off.
 */
internal fun PreferenceFragmentCompat.hideUnlessUsed() {
    val unlocked = ShizukuSettings.isDevOptionsUnlocked()
    for (key in DEVELOPER_ROWS) {
        val pref = findPreference<Preference>(key) ?: continue
        val show = unlocked || (pref as? TwoStatePreference)?.isChecked == true
        val parent = pref.parent as? CollapsiblePreferenceCategory
        if (parent != null) parent.setChildAvailable(key, show) else pref.isVisible = show
    }
}
