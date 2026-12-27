package af.shizuku.manager.plugin

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * A self-describing Plus feature that can be discovered and launched via [PlusFeatureRegistry].
 *
 * Built-in modules (AI Core, Dhizuku, APK virus scanning, Scripting) are listed in the Modules &
 * Plugins hub under "Built-in Plus Modules". A module owns its settings screen: the AI Core,
 * Dhizuku and virus-scanning rows were moved out of Experimental, Root integration and Startup &
 * behavior into modules (same keys and defaults, so stored values and backups carry over), and
 * each old screen keeps one row that opens the module. These are bundled with the app, not
 * downloadable plugins; [PluginManager] only loads Sentry's pinned entry class.
 */
interface PlusFeatureModule {
    /** Stable, unique identifier - used as the registry key. */
    val id: String

    @get:StringRes
    val titleRes: Int

    @get:StringRes
    val summaryRes: Int

    @get:DrawableRes
    val iconRes: Int

    /** Whether this module is listed (and searchable) right now; risky previews can stay hidden. */
    fun isAvailable(): Boolean = true

    /** Whether the feature is switched on, or null when it has no switch. */
    fun isOn(context: Context): Boolean? = null

    /** Builds the Intent that launches this feature's UI. */
    fun launchIntent(context: Context): Intent
}
