package af.shizuku.manager.plugin.modules

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PlusFeatureModule
import af.shizuku.manager.settings.AiCoreModuleFragment
import af.shizuku.manager.settings.SettingsActivity
import android.content.Context
import android.content.Intent

/** Built-in module: AI Core, NPU acceleration, window crawler and continuity bridge. */
object AiCoreModule : PlusFeatureModule {
    override val id: String = "ai_core"
    override val titleRes: Int = R.string.module_ai_core_title
    override val summaryRes: Int = R.string.module_ai_core_summary
    override val iconRes: Int = R.drawable.ic_sparkle_24

    /** Still a developer preview: shown once Developer options are unlocked, or while any part of it is on. */
    override fun isAvailable(): Boolean =
        ShizukuSettings.isDevOptionsUnlocked() ||
            ShizukuSettings.isAiCoreMasterEnabled() ||
            ShizukuSettings.isAICorePlusEnabled() ||
            ShizukuSettings.isAICoreExperimentalEnabled()

    override fun isOn(context: Context): Boolean = ShizukuSettings.isAiCoreMasterEnabled()

    override fun launchIntent(context: Context): Intent =
        Intent(context, SettingsActivity::class.java)
            .putExtra(SettingsActivity.EXTRA_INITIAL_FRAGMENT, AiCoreModuleFragment::class.java.name)
}
