package af.shizuku.manager.settings

import af.shizuku.manager.BuildConfig
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ShizukuSettings.Keys
import android.content.SharedPreferences

/**
 * Switches whose default isn't a constant: it comes from another setting or the build flavor.
 *
 * A preference screen shows an unset key with its XML default, while the getter computed
 * something else, so the switch could read off while the feature was on (#761 follow-up).
 * Each entry is written once, at app start, before anything reads it; after that the stored
 * value is the single source for both the screen and the code, and getters can use a plain
 * constant default.
 *
 * To add one: register the key here and give the getter the XML's default.
 * DerivedDefaultsTest fails when an XML switch and its getter disagree without an entry here.
 */
object DerivedDefaults {
    class Entry(
        val key: String,
        /** [existing] is true for an update or restored backup, false for a new install. */
        val compute: (SharedPreferences, Boolean) -> Boolean,
    )

    val entries: List<Entry> =
        listOf(
            // Used to be covered by the USB toggle; keep what existing setups had.
            Entry(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING) { p, _ ->
                p.getBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, false)
            },
            // Legacy clients look for the Drop-In package; see docs/MT_COMPAT.md.
            Entry(Keys.KEY_LEGACY_RISH_KEEPALIVE) { _, _ -> "dropin" == flavor },
            // Device hardening used to be one switch. Each part starts as that switch was, so
            // nobody's setup changes. New installs keep the two parts that touch the whole system
            // (the phantom-process limit, other apps' Doze exemptions) off.
            Entry(Keys.KEY_DEVICE_HARDENING_OWN_BATTERY) { p, _ -> hardeningParent(p) },
            Entry(Keys.KEY_DEVICE_HARDENING_STAGE_BINARY) { p, _ -> hardeningParent(p) },
            Entry(Keys.KEY_DEVICE_HARDENING_PHANTOM_LIMIT) { p, existing -> existing && hardeningParent(p) },
            Entry(Keys.KEY_DEVICE_HARDENING_ALLOW_OTHERS) { p, existing -> existing && hardeningParent(p) },
        )

    private fun hardeningParent(p: SharedPreferences) = p.getBoolean(Keys.KEY_DEVICE_HARDENING_ENABLED, true)

    @JvmStatic
    val keys: Set<String> get() = entries.mapTo(HashSet()) { it.key }

    internal var flavor: String = BuildConfig.FLAVOR

    /**
     * Writes every absent entry. Order matters only if one entry reads another's key. An update
     * is told from a new install by a stored parent setting or the keys earlier builds leave
     * behind; seed runs before the start-up code writes any of them.
     */
    @JvmStatic
    fun seed(prefs: SharedPreferences) {
        val missing = entries.filterNot { prefs.contains(it.key) }
        if (missing.isEmpty()) return
        val existing = prefs.contains(Keys.KEY_DEVICE_HARDENING_ENABLED) || ShizukuSettings.hasEarlierBuildSettings(prefs)
        val editor = prefs.edit()
        missing.forEach { editor.putBoolean(it.key, it.compute(prefs, existing)) }
        editor.apply()
    }

    /**
     * After a backup import: an entry the backup doesn't hold comes from a build before it
     * existed, so it is derived from the restored settings as an update would (a backup with
     * hardening on and no part keys restores every part on). [skip] holds keys that are never
     * restored (per-device values), which keep what this device has.
     */
    @JvmStatic
    fun seedAfterRestore(
        prefs: SharedPreferences,
        inBackup: (String) -> Boolean,
        skip: Set<String>,
    ) {
        val editor = prefs.edit()
        var changed = false
        entries.forEach {
            if (it.key in skip || inBackup(it.key)) return@forEach
            editor.putBoolean(it.key, it.compute(prefs, true))
            changed = true
        }
        if (changed) editor.apply()
    }
}
