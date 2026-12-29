package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.os.Bundle

/**
 * AI Core built-in module (Modules & Plugins): the AI Core master and child switches, NPU
 * acceleration, the window crawler and the continuity bridge. They used to sit in Experimental; the
 * keys, defaults and parent/child dependencies are unchanged. The rows are Plus rows, which gate
 * and sync themselves, so there is no extra wiring.
 */
class AiCoreModuleFragment : BaseSettingsFragment() {
    override fun getTitle(): CharSequence? = getString(R.string.module_ai_core_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_module_ai_core, rootKey)

        // The continuity bridge can't do anything yet: it stays out of sight unless Developer
        // options are unlocked or it is already on (as it did in Experimental).
        hideUnlessUsed(listOf("continuity_bridge_enabled"))
    }
}
