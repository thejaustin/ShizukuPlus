package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.modules.AiCoreModule
import android.content.Context
import android.os.Build
import org.xmlpull.v1.XmlPullParser
import timber.log.Timber

object SettingsSearchEngine {
    data class SettingItem(
        val key: String?,
        val title: String,
        val summary: String?,
        val category: String?,
        val fragmentClass: String,
        val xmlResId: Int,
        val iconResId: Int = 0,
        val categoryKey: String? = null,
    )

    /** A keyed category on one of the settings pages, as a target for "Move to". */
    data class PageCategory(
        val fragmentClass: String,
        val key: String,
        val title: String,
    )

    private var indexedItems: List<SettingItem>? = null
    private var indexedCategories: List<PageCategory> = emptyList()

    fun categories(context: Context): List<PageCategory> {
        init(context)
        return indexedCategories
    }

    /** "PersonalizationSettingsFragment" -> "Personalization". */
    fun pageName(fragmentClass: String): String =
        fragmentClass
            .substringAfterLast('.')
            .removeSuffix("Fragment")
            .removeSuffix("Settings")
            .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")

    fun reset() {
        indexedItems = null
    }

    private val screens =
        mapOf(
            R.xml.settings_personalization to "af.shizuku.manager.settings.PersonalizationSettingsFragment",
            R.xml.settings_behavior to "af.shizuku.manager.settings.BehaviorSettingsFragment",
            R.xml.settings_advanced to "af.shizuku.manager.settings.AdvancedSettingsFragment",
            R.xml.settings_developer_options to "af.shizuku.manager.settings.DeveloperOptionsFragment",
            R.xml.settings_experimental to "af.shizuku.manager.settings.ExperimentalSettingsFragment",
            R.xml.settings_root_integration to "af.shizuku.manager.settings.RootIntegrationSettingsFragment",
            R.xml.settings_about to "af.shizuku.manager.settings.AboutSettingsFragment",
            R.xml.settings_module_ai_core to "af.shizuku.manager.settings.AiCoreModuleFragment",
            R.xml.settings_module_dhizuku to "af.shizuku.manager.settings.DhizukuModuleFragment",
            R.xml.settings_module_apk_scan to "af.shizuku.manager.settings.ApkScanModuleFragment",
        )

    fun init(context: Context) {
        if (indexedItems != null) return
        val items = mutableListOf<SettingItem>()
        val cats = mutableListOf<PageCategory>()

        val namespace = "http://schemas.android.com/apk/res/android"

        for ((xmlId, fragmentClass) in screens) {
            try {
                val parser = context.resources.getXml(xmlId)
                var eventType = parser.eventType
                var currentCategory: String? = null
                var currentCategoryKey: String? = null

                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        val tagName = parser.name
                        if (tagName == "PreferenceCategory" ||
                            tagName == "af.shizuku.manager.settings.CollapsiblePreferenceCategory" ||
                            tagName.endsWith("PreferenceCategory")
                        ) {
                            val catTitleResId = parser.getAttributeResourceValue(namespace, "title", 0)
                            currentCategory = if (catTitleResId != 0) context.getString(catTitleResId) else parser.getAttributeValue(namespace, "title")
                            currentCategoryKey = parser.getAttributeValue(namespace, "key")
                            val ck = currentCategoryKey
                            if (ck != null && !currentCategory.isNullOrBlank() && !SettingsLayoutStore.isLocked(ck)) {
                                cats.add(PageCategory(fragmentClass, ck, currentCategory))
                            }
                        } else if (tagName != "PreferenceScreen") {
                            val key = parser.getAttributeValue(namespace, "key")

                            val titleResId = parser.getAttributeResourceValue(namespace, "title", 0)
                            val title = if (titleResId != 0) context.getString(titleResId) else parser.getAttributeValue(namespace, "title")

                            val summaryResId = parser.getAttributeResourceValue(namespace, "summary", 0)
                            val summary = if (summaryResId != 0) context.getString(summaryResId) else parser.getAttributeValue(namespace, "summary")

                            val iconResId = parser.getAttributeResourceValue(namespace, "icon", 0)

                            if (!title.isNullOrBlank()) {
                                items.add(SettingItem(key, title, summary, currentCategory, fragmentClass, xmlId, iconResId, currentCategoryKey))
                            }
                        }
                    }
                    eventType = parser.next()
                }
            } catch (e: Exception) {
                Timber.tag("SettingsSearchEngine").w(e, "Failed to index preferences from XML")
            }
        }
        indexedItems = items
        indexedCategories = cats
    }

    fun findItemByKey(
        context: Context,
        key: String,
    ): SettingItem? {
        init(context)
        val direct = indexedItems?.firstOrNull { it.key == key }
        if (direct != null) return direct

        val namespace = "http://schemas.android.com/apk/res/android"
        for ((xmlId, fragmentClass) in screens) {
            try {
                val parser = context.resources.getXml(xmlId)
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        val k = parser.getAttributeValue(namespace, "key")
                        if (k == key) {
                            val titleRes = parser.getAttributeResourceValue(namespace, "title", 0)
                            val title = if (titleRes != 0) context.getString(titleRes) else (parser.getAttributeValue(namespace, "title") ?: key)
                            val iconRes = parser.getAttributeResourceValue(namespace, "icon", 0)
                            return SettingItem(key, title, null, null, fragmentClass, xmlId, iconRes)
                        }
                    }
                    eventType = parser.next()
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** Whether [key] is a setting the user could find by searching right now. */
    fun isReachable(
        context: Context,
        key: String,
    ): Boolean {
        val item = findItemByKey(context, key) ?: return false
        return matches(
            item,
            "",
            ShizukuSettings.isDevOptionsUnlocked(),
            ShizukuSettings.isExperimentalAppIdentityEnabled(),
            ShizukuSettings.isExpressiveControlsPreviewEnabled(),
            layout = null,
        )
    }

    fun search(
        context: Context,
        query: String,
    ): List<SettingItem> {
        init(context)
        val items = indexedItems ?: return emptyList()
        if (query.isBlank()) return emptyList()
        val q = query.trim().lowercase()
        val devUnlocked = ShizukuSettings.isDevOptionsUnlocked()
        val appIdentityOn = ShizukuSettings.isExperimentalAppIdentityEnabled()
        val expressivePreview = ShizukuSettings.isExpressiveControlsPreviewEnabled()

        val layout = if (ShizukuSettings.isSettingsLayoutEditorEnabled()) SettingsLayoutStore.load() else null
        return items.mapNotNull { item ->
            if (!matches(item, q, devUnlocked, appIdentityOn, expressivePreview, layout)) null else applyLayout(item, layout)
        }
    }

    /** Shows a row the way the user's layout does: renamed, re-iconed, and on the page it was moved to. */
    private fun applyLayout(
        item: SettingItem,
        layout: SettingsLayout?,
    ): SettingItem {
        val k = item.key ?: return item
        if (layout == null || SettingsLayoutStore.isLocked(k)) return item
        val move = layout.moves[k]
        val cross =
            move
                ?.takeIf { it.contains('#') }
                ?.substringBefore('#')
                ?.let { SettingsPages.classOf(it) }
                ?.takeIf { it != item.fragmentClass }
        return item.copy(
            key = if (cross != null) SettingsLayoutStore.SHORTCUT_PREFIX + k else k,
            title = layout.titles[k] ?: item.title,
            iconResId = layout.iconNames[k]?.let { SettingsLayoutStore.icons[it] } ?: item.iconResId,
            fragmentClass = cross ?: item.fragmentClass,
            category = if (cross != null) null else item.category,
            categoryKey = if (cross != null) null else item.categoryKey,
        )
    }

    private fun matches(
        item: SettingItem,
        q: String,
        devUnlocked: Boolean,
        appIdentityOn: Boolean,
        expressivePreview: Boolean,
        layout: SettingsLayout?,
    ): Boolean =
        run {
            if (!devUnlocked && item.fragmentClass == "af.shizuku.manager.settings.DeveloperOptionsFragment") return@run false
            // Experimental > Developer previews is hidden until Developer options are unlocked.
            if (!devUnlocked && item.categoryKey == DEV_PREVIEWS_CATEGORY) return@run false
            if (!devUnlocked && item.key == DEV_OPTIONS_LINK) return@run false
            if (!devUnlocked && item.key in DEVELOPER_ROWS && !ShizukuSettings.getPreferences().getBoolean(item.key, false)) return@run false
            // Notes on a page, not settings.
            if (item.key in NOTICE_KEYS) return@run false
            // Android 15 and later always draw edge to edge; the page hides the switch.
            if (item.key == EDGE_TO_EDGE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) return@run false
            // Built-in modules that are hidden right now (AI Core preview) stay out of search too.
            if ((item.fragmentClass == AI_CORE_FRAGMENT || item.key == AI_CORE_LINK) && !AiCoreModule.isAvailable()) return@run false
            // Experimental app identity rows stay out of search while the dev toggle is off.
            if (!appIdentityOn && (item.key == APP_IDENTITY_CATEGORY || item.categoryKey == APP_IDENTITY_CATEGORY)) return@run false
            // The page drops its bootloader group on a locked bootloader.
            if (item.categoryKey == BOOTLOADER_CATEGORY && !RootIntegrationSettingsFragment.isBootloaderUnlocked()) return@run false
            // Toggle button groups only exists with the expressive controls preview on.
            if (!expressivePreview && item.key in TOGGLE_GROUP_KEYS) return@run false
            val custom = item.key?.let { layout?.titles?.get(it) }
            (custom != null && custom.lowercase().contains(q)) ||
                item.title.lowercase().contains(q) ||
                (item.summary != null && item.summary.lowercase().contains(q)) ||
                (item.category != null && item.category.lowercase().contains(q))
        }

    private val TOGGLE_GROUP_KEYS = setOf("root_mocking_group", "verify_apk_group")
    private val NOTICE_KEYS = setOf("interceptor_notice_su", "interceptor_notice_mock")
    private const val DEV_OPTIONS_LINK = "nav_developer_options"
    private const val AI_CORE_LINK = "moved_ai_core_module"
    private const val EDGE_TO_EDGE = "edge_to_edge_enabled"
    private const val DEV_PREVIEWS_CATEGORY = "category_experimental"
    private const val AI_CORE_FRAGMENT = "af.shizuku.manager.settings.AiCoreModuleFragment"
    private const val APP_IDENTITY_CATEGORY = "category_app_identity"
    private const val BOOTLOADER_CATEGORY = "category_unlocked_bootloader"
}
