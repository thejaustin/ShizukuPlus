package af.shizuku.manager.settings

import af.shizuku.manager.BuildConfig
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
        val compute: (SharedPreferences) -> Boolean,
    )

    val entries: List<Entry> =
        listOf(
            // Used to be covered by the USB toggle; keep what existing setups had.
            Entry(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING) {
                it.getBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, false)
            },
            // Legacy clients look for the Drop-In package; see docs/MT_COMPAT.md.
            Entry(Keys.KEY_LEGACY_RISH_KEEPALIVE) { "dropin" == flavor },
        )

    @JvmStatic
    val keys: Set<String> get() = entries.mapTo(HashSet()) { it.key }

    internal var flavor: String = BuildConfig.FLAVOR

    /** Writes every absent entry. Order matters only if one entry reads another's key. */
    @JvmStatic
    fun seed(prefs: SharedPreferences) {
        val missing = entries.filterNot { prefs.contains(it.key) }
        if (missing.isEmpty()) return
        val editor = prefs.edit()
        missing.forEach { editor.putBoolean(it.key, it.compute(prefs)) }
        editor.apply()
    }
}
