package af.shizuku.manager.settings

import android.os.Bundle

/**
 * Top-level entry Activity for the Modules & Plugins tab in [af.shizuku.manager.widget.FloatingNavBar].
 * Delegates all chrome/search/theming to [SettingsActivity] with [PluginsSettingsFragment] as root.
 */
class ModulesPluginsActivity : SettingsActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        intent.putExtra(EXTRA_INITIAL_FRAGMENT, PluginsSettingsFragment::class.java.name)
        super.onCreate(savedInstanceState)
    }
}
