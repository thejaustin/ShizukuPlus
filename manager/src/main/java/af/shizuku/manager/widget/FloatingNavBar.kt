package af.shizuku.manager.widget

import af.shizuku.manager.MainActivity
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.home.HomeActivity
import af.shizuku.manager.home.SystemHubActivity
import af.shizuku.manager.ktx.startWithSceneTransition
import af.shizuku.manager.management.ApplicationManagementActivity
import af.shizuku.manager.settings.RootCompatibilityActivity
import af.shizuku.manager.settings.ServiceDoctorActivity
import af.shizuku.manager.settings.SettingsActivity
import af.shizuku.manager.shell.ShellTutorialActivity
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.MotionUtils.applySpringTouch
import af.shizuku.manager.utils.MotionUtils.cancelAllSprings
import af.shizuku.manager.utils.MotionUtils.springTo
import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.drawToBitmap
import androidx.core.widget.NestedScrollView
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import rikka.core.util.ResourceUtils
import timber.log.Timber
import kotlin.math.min

/**
 * Optional floating navigation bar (#498).
 *
 * Attached from an [Application.ActivityLifecycleCallbacks] to the content root of the top-level
 * screens, supporting 2 to 5 customizable, reorderable destinations (e.g. Home centered).
 */
object FloatingNavBar : Application.ActivityLifecycleCallbacks {
    const val KEY_ENABLED = "floating_nav_enabled"
    const val KEY_STYLE = "floating_nav_style"
    const val KEY_TABS = "floating_nav_tabs"
    const val KEY_TAB_ORDER = "floating_nav_tab_order"
    private const val DEFAULT_TAB_ORDER = "home,apps,hub,settings"
    private const val COMPACT_MAX_WIDTH_DP = 300

    const val STYLE_FLOATING = "floating"
    const val STYLE_DOCKED = "docked"
    const val STYLE_COMPACT = "compact"
    const val STYLE_CAPSULE = "capsule"

    fun getStyle(): String =
        runCatching { ShizukuSettings.getPreferences().getString(KEY_STYLE, STYLE_DOCKED) }.getOrNull() ?: STYLE_DOCKED

    fun setStyle(style: String) {
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString(KEY_STYLE, style)
            .apply()
    }

    /** One entry of a tab's long-press menu: an existing screen reachable from that tab. */
    data class Shortcut(
        @StringRes val titleRes: Int,
        @DrawableRes val iconRes: Int,
        val target: Class<out Activity>,
    )

    private val SC_DOCTOR = Shortcut(R.string.home_service_doctor_title, R.drawable.ic_medical_services_24, ServiceDoctorActivity::class.java)
    private val SC_TERMINAL = Shortcut(R.string.home_terminal_title, R.drawable.ic_terminal_24, ShellTutorialActivity::class.java)
    private val SC_ROOT = Shortcut(R.string.settings_main_nav_root_compat_title, R.drawable.ic_root_24, RootCompatibilityActivity::class.java)
    private val SC_SCRIPTING =
        Shortcut(R.string.scripting_title, R.drawable.ic_code_24, af.shizuku.manager.scripting.ScriptingActivity::class.java)

    data class TabSpec(
        val key: String,
        val id: Int,
        @StringRes val titleRes: Int,
        @StringRes val descRes: Int,
        @DrawableRes val iconRes: Int,
        val targetClass: Class<out Activity>,
        val shortcuts: List<Shortcut> = emptyList(),
    )

    /** What Reset in the bar editor goes back to; the same tabs as [DEFAULT_TAB_ORDER]. */
    val DEFAULT_TABS = DEFAULT_TAB_ORDER.split(",")

    val ALL_TABS: List<TabSpec> =
        listOf(
            TabSpec("home", R.id.nav_home, R.string.nav_home, R.string.nav_tab_home_desc, R.drawable.ic_nav_home_24, MainActivity::class.java, shortcuts = listOf(SC_DOCTOR, SC_TERMINAL)),
            TabSpec(
                "apps",
                R.id.nav_apps,
                R.string.nav_apps,
                R.string.nav_tab_apps_desc,
                R.drawable.ic_nav_apps_24,
                ApplicationManagementActivity::class.java,
                shortcuts =
                    listOf(
                        Shortcut(R.string.home_permission_manager_title, R.drawable.ic_permission_shizuku, af.shizuku.manager.permissionmanager.PermissionManagerActivity::class.java),
                        Shortcut(R.string.app_profiles_title, R.drawable.ic_settings_suggest_24, af.shizuku.manager.automation.AppProfilesActivity::class.java),
                        Shortcut(R.string.home_backup_title, R.drawable.ic_restore_24, af.shizuku.manager.backup.AppBackupActivity::class.java),
                    ),
            ),
            TabSpec(
                "hub",
                R.id.nav_hub,
                R.string.nav_hub,
                R.string.nav_tab_hub_desc,
                R.drawable.ic_nav_hub_24,
                SystemHubActivity::class.java,
                shortcuts =
                    listOf(
                        Shortcut(R.string.home_device_control_title, R.drawable.ic_devices_24, af.shizuku.manager.devicecontrol.DeviceControlActivity::class.java),
                        SC_SCRIPTING,
                    ),
            ),
            TabSpec("doctor", R.id.nav_doctor, R.string.home_service_doctor_title, R.string.nav_tab_doctor_desc, R.drawable.ic_medical_services_24, ServiceDoctorActivity::class.java, shortcuts = listOf(SC_ROOT)),
            TabSpec("terminal", R.id.nav_terminal, R.string.nav_terminal, R.string.nav_tab_terminal_desc, R.drawable.ic_terminal_24, ShellTutorialActivity::class.java, shortcuts = listOf(SC_SCRIPTING)),
            TabSpec("plugins", R.id.nav_plugins, R.string.nav_plugins, R.string.nav_tab_plugins_desc, R.drawable.ic_integration_instructions_24, af.shizuku.manager.settings.ModulesPluginsActivity::class.java),
            TabSpec("settings", R.id.nav_settings, R.string.nav_settings, R.string.nav_tab_settings_desc, R.drawable.ic_settings_outline_24, SettingsActivity::class.java, shortcuts = listOf(SC_ROOT, SC_DOCTOR)),
        )

    fun tabForKey(key: String): TabSpec? = ALL_TABS.firstOrNull { it.key == key }

    fun tabForId(id: Int): TabSpec? = ALL_TABS.firstOrNull { it.id == id }

    fun getActiveTabs(): List<TabSpec> {
        val prefs = ShizukuSettings.getPreferences()
        val rawOrder = runCatching { prefs.getString(KEY_TAB_ORDER, null) }.getOrNull()
        val keys =
            if (!rawOrder.isNullOrBlank()) {
                rawOrder.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                val legacyTabs = runCatching { prefs.getStringSet(KEY_TABS, null) }.getOrNull()
                if (legacyTabs != null) {
                    val list = mutableListOf("home")
                    if ("apps" in legacyTabs) list.add("apps")
                    if ("hub" in legacyTabs) list.add("hub")
                    list.add("settings")
                    list
                } else {
                    DEFAULT_TAB_ORDER.split(",")
                }
            }
        val resolved =
            keys
                .mapNotNull { tabForKey(it) }
                .filter { it.key != "plugins" || ShizukuSettings.isExperimentalModulesPluginsEnabled() }
                .distinctBy { it.key }
        val clamped = resolved.take(5)
        return if (clamped.size >= 2) clamped else listOfNotNull(tabForKey("home"), tabForKey("apps"), tabForKey("settings"))
    }

    fun setActiveTabOrder(keys: List<String>) {
        val valid = keys.mapNotNull { tabForKey(it) }.distinctBy { it.key }.take(5)
        if (valid.size < 2) return
        val raw = valid.joinToString(",") { it.key }
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString(KEY_TAB_ORDER, raw)
            .putStringSet(KEY_TABS, valid.map { it.key }.toSet())
            .apply()
    }

    fun getActiveTabOrderNames(context: Context): List<String> =
        getActiveTabs().map { context.getString(it.titleRes) }

    fun currentOrder(): List<Int> = getActiveTabs().map { it.id }

    private fun isTabShown(itemId: Int): Boolean = itemId in currentOrder()

    /** The tab this process showed last, so a page opened another way still glides from there. */
    private var lastSelected = 0

    private const val TAG = "FloatingNavBar"
    private const val MAX_WIDTH_DP = 440
    private const val SIDE_MARGIN_DP = 24
    private const val BOTTOM_MARGIN_DP = 12

    private var current: java.lang.ref.WeakReference<Activity>? = null

    /** The edit in progress, or null. It belongs to one screen; see [NavBarEditor]. */
    private var editor: NavBarEditor? = null

    /** An edit cut off by a rotation or theme change, to go on with once the screen is back. */
    private var interruptedEdit: Pair<Class<out Activity>, af.shizuku.manager.settings.NavEditState>? = null

    private fun editorFor(activity: Activity): NavBarEditor? = editor?.takeIf { it.activity === activity }

    /** Starts editing the bar in place on [activity]. */
    fun edit(activity: Activity) = startEditing(activity, null)

    private fun startEditing(
        activity: Activity,
        restored: af.shizuku.manager.settings.NavEditState?,
    ) {
        if (activity !is androidx.activity.ComponentActivity || !isEnabled()) return
        if (editor != null || activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        clearPendingPopup()
        // An older editor may still be fading out.
        content.findViewById<View>(R.id.floating_nav_editor)?.let { content.removeView(it) }
        editor = NavBarEditor(activity, restored).also { it.attach(content) }
        // Shows the bar even on a screen whose own tab is off it.
        sync(activity)
    }

    fun finishEditing() {
        val done = editor ?: return
        editor = null
        done.detach()
        // Leaving in the middle of a swap: no other step stops the trembling.
        done.activity.findViewById<BottomNavigationView>(R.id.floating_nav)?.let { wiggle(it, false) }
        sync(done.activity)
    }

    /** The room the buttons below the bar need is known (or changed): lift the bar above them. */
    internal fun onEditorMarginChanged(editor: NavBarEditor) {
        if (this.editor !== editor) return
        editor.activity.findViewById<View>(R.id.floating_nav_root)?.let { ViewCompat.requestApplyInsets(it) }
    }

    /** A step that leaves the settings alone (starting or dropping a swap) still changes the look. */
    internal fun onEditStateChanged(editor: NavBarEditor) {
        if (this.editor !== editor) return
        editor.activity.findViewById<BottomNavigationView>(R.id.floating_nav)?.let { nav ->
            nav.doOnLayout { wiggle(nav, editor.state.pendingReplace != null) }
        }
    }

    /** Every tab trembles while the bar waits to hear which one to swap out. */
    private fun wiggle(
        nav: BottomNavigationView,
        on: Boolean,
    ) {
        for (i in 0 until nav.menu.size()) {
            val item = nav.findViewById<View>(nav.menu.getItem(i).itemId) ?: continue
            val icon = item.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container) ?: continue
            (icon.getTag(R.id.tag_nav_wiggle) as? android.animation.Animator)?.cancel()
            icon.setTag(R.id.tag_nav_wiggle, null)
            icon.rotation = 0f
            if (!on || ShizukuSettings.getAnimationDurationScale() <= 0f) continue
            val tremble =
                android.animation.ObjectAnimator.ofFloat(icon, View.ROTATION, -5f, 5f).apply {
                    duration = 130
                    // Neighbours out of step, so it reads as loose tiles and not as a shaking bar.
                    if (i % 2 == 1) setCurrentFraction(1f)
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                }
            icon.setTag(R.id.tag_nav_wiggle, tremble)
            tremble.start()
        }
    }

    // Held strongly: SharedPreferences keeps listeners in a weak map.
    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_ENABLED ||
                key == KEY_STYLE ||
                // KEY_TABS is the legacy mirror written together with KEY_TAB_ORDER; reacting to
                // both made every reorder rebuild the bar twice.
                key == KEY_TAB_ORDER ||
                key == ShizukuSettings.Keys.KEY_FLOATING_NAV_LABEL_MODE ||
                key == ShizukuSettings.Keys.KEY_FLOATING_NAV_AUTOHIDE ||
                key == ShizukuSettings.Keys.KEY_SHAPE_STYLE ||
                key == ShizukuSettings.Keys.KEY_LAST_GRANTED_APP_COUNT ||
                key == ShizukuSettings.Keys.KEY_AMOLED_PLUS
            ) {
                current?.get()?.let { sync(it) }
            }
        }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
        runCatching { ShizukuSettings.getPreferences().registerOnSharedPreferenceChangeListener(prefsListener) }
            .onFailure { Timber.tag(TAG).w(it, "Could not observe floating-nav setting") }
        af.shizuku.manager.home.HomeEditMode.addListener {
            current?.get()?.let { act ->
                val content = act.findViewById<ViewGroup>(android.R.id.content)
                val root = content?.findViewById<View>(R.id.floating_nav_root)
                if (root != null) {
                    updateEditModeVisuals(act, root)
                }
            }
        }
    }

    fun isEnabled(): Boolean = runCatching { ShizukuSettings.getPreferences().getBoolean(KEY_ENABLED, false) }.getOrDefault(false)

    /**
     * True when this screen is a tab on the bar right now (bar on and its tab kept): it's then an
     * M3 top-level destination and shows no back arrow. Same test sync() uses to attach the bar.
     */
    fun isTopLevel(activity: Activity): Boolean = isEnabled() && itemFor(activity)?.let { isTabShown(it) } == true

    private fun itemFor(activity: Activity): Int? =
        when (activity) {
            is MainActivity, is HomeActivity -> R.id.nav_home
            is ApplicationManagementActivity -> R.id.nav_apps
            is SystemHubActivity -> R.id.nav_hub
            is ServiceDoctorActivity -> R.id.nav_doctor
            is ShellTutorialActivity -> R.id.nav_terminal
            is af.shizuku.manager.settings.ModulesPluginsActivity -> R.id.nav_plugins
            is SettingsActivity -> R.id.nav_settings
            else -> null
        }

    private fun targetFor(itemId: Int): Class<out Activity>? =
        when (itemId) {
            R.id.nav_home -> MainActivity::class.java
            R.id.nav_apps -> ApplicationManagementActivity::class.java
            R.id.nav_hub -> SystemHubActivity::class.java
            R.id.nav_doctor -> ServiceDoctorActivity::class.java
            R.id.nav_terminal -> ShellTutorialActivity::class.java
            R.id.nav_plugins -> af.shizuku.manager.settings.ModulesPluginsActivity::class.java
            R.id.nav_settings -> SettingsActivity::class.java
            else -> null
        }

    private fun sync(
        activity: Activity,
        resumed: Boolean = false,
    ) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val existing = content.findViewById<View>(R.id.floating_nav_root)
        val activeTabs = getActiveTabs()
        val order = activeTabs.map { it.id }
        val editing = editorFor(activity)
        // 0 only while editing: this screen's own tab is off the bar, and nothing is selected.
        val selected = itemFor(activity)?.takeIf { it in order } ?: 0
        if (!isEnabled() || (selected == 0 && editing == null)) {
            existing?.let { content.removeView(it) }
            af.shizuku.manager.app.SnackbarHelper
                .attachBar(null)
            return
        }
        val isNew = existing == null
        val root =
            existing ?: activity.layoutInflater.inflate(R.layout.floating_nav_bar, content, false).also {
                content.addView(it)
                it.applySpringTouch(scale = 0.98f)
            }
        if (!isNew) {
            root.animate().cancel()
            root.alpha = 1f
            root.translationY = 0f
            root.scaleX = 1f
            root.scaleY = 1f
            root.visibility = View.VISIBLE
            barStates[root]?.hidden = false
        }
        val nav = root.findViewById<BottomNavigationView>(R.id.floating_nav)

        // Ensure menu contains the active tabs in exact order
        val currentMenuIds = (0 until nav.menu.size()).map { nav.menu.getItem(it).itemId }
        if (currentMenuIds != order) {
            val glideFrom = if (editing != null && !tabsAlreadyInPlace) tabPositions(nav) else null
            tabsAlreadyInPlace = false
            if (editing != null) wiggle(nav, false)
            // Item views are about to be reused; stop springs and drop what a drag left on them.
            (nav.getChildAt(0) as? ViewGroup)?.children?.forEach { item ->
                item.cancelAllSprings()
                item.translationX = 0f
                item.scaleX = 1f
                item.scaleY = 1f
                item.alpha = 1f
            }
            nav.menu.clear()
            activeTabs.forEach { tab ->
                val item = nav.menu.add(android.view.Menu.NONE, tab.id, android.view.Menu.NONE, tab.titleRes)
                item.setIcon(barIcon(tab.iconRes))
            }
            glideFrom?.let { old -> nav.doOnLayout { settleTabs(nav, old) } }
        }

        // Arriving from another tab (cold or warm switch): start on the previous tab and glide the
        // indicator across, so the bar reads as one persistent control across screens.
        val arrival = if (resumed) TabSwitchMotion.take(activity, selected) else null
        val from = arrival?.from ?: lastSelected
        if (selected != 0) lastSelected = selected
        // Setting selectedItemId on the tab that is already selected fires the reselect listener,
        // which pops Settings sub-pages to root; drop both listeners while selecting in code.
        nav.setOnItemSelectedListener(null)
        nav.setOnItemReselectedListener(null)
        if (selected == 0) {
            clearSelection(nav)
            nav.doOnLayout {
                pillOf(nav)?.visibility = View.INVISIBLE
                applyLabels(nav, 0, false)
                fitLabels(nav, order)
            }
        } else if (from in order && from != selected) {
            nav.selectedItemId = selected
            nav.doOnLayout {
                applyLabels(nav, from, false)
                fitLabels(nav, order)
                movePill(nav, from, false)
                // The tapped bar's pill is on its way already: go on from where it was drawn last.
                val done = arrival?.tappedPill?.get()?.glideProgress ?: 0f
                applyLabels(nav, selected, done < 0.5f)
                movePill(nav, selected, true, done)
                animateTabSelection(nav, selected, (done * NavIndicatorMath.TRANSITION_MS).toLong())
            }
        } else {
            nav.selectedItemId = selected
            nav.doOnLayout {
                pillOf(nav)?.visibility = View.VISIBLE
                applyLabels(nav, selected, false)
                movePill(nav, selected, true)
                fitLabels(nav, order)
            }
        }
        if (arrival != null) TabSwitchMotion.slideIn(content, TabSwitchMotion.direction(order, arrival.from, selected))
        if (editing == null) {
            attachSelectListener(activity, nav, selected)
            attachLongPressListeners(activity, nav)
        }
        updateBadges(activity, nav)
        restoreA11yFocus(nav)
        if (isNew && from == 0 && ShizukuSettings.isExpressiveAnimationsEnabled()) playEntrance(root)
        if (isNew) {
            watchScrolling(content, root)
            // Label fitting, text size and bar style all move the icon row after icons were placed.
            nav.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                replaceIcons(nav)
                // A new bar style gives the tabs new places: the pill and the label size follow.
                if (oldRight > oldLeft && right - left != oldRight - oldLeft) {
                    nav.post {
                        val ids = currentOrder()
                        fitLabels(nav, ids)
                        if (nav.selectedItemId in ids) movePill(nav, nav.selectedItemId, false)
                    }
                }
            }
            root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> editorFor(activity)?.barHeight = v.height }
        }
        editing?.barHeight = root.height

        layoutBar(activity, root)
        updateEditModeVisuals(activity, root)
        root.bringToFront()
        ViewCompat.requestApplyInsets(root)
        root.post {
            // The lifted bar would reserve room the page never gives back.
            if (editorFor(activity) == null) reserveSpace(content, root)
            af.shizuku.manager.app.SnackbarHelper
                .attachBar(root)
        }
    }

    /** Set when a drag has already put the tabs where the rebuilt bar will draw them. */
    private var tabsAlreadyInPlace = false

    private fun tabPositions(nav: BottomNavigationView): Map<Int, Float> =
        (0 until nav.menu.size()).mapNotNull { nav.findViewById<View>(nav.menu.getItem(it).itemId) }.associate { it.id to it.x }

    /** After an edit rebuilt the bar: tabs that stayed glide over from [old], a new one pops in. */
    private fun settleTabs(
        nav: BottomNavigationView,
        old: Map<Int, Float>,
    ) {
        val spatial = com.google.android.material.R.attr.motionSpringFastSpatial
        for (i in 0 until nav.menu.size()) {
            val item = nav.findViewById<View>(nav.menu.getItem(i).itemId) ?: continue
            val before = old[item.id]
            if (before != null) {
                item.translationX = before - item.left
                item.springTo(SpringAnimation.TRANSLATION_X, 0f, spatial)
            } else {
                item.scaleX = 0.5f
                item.scaleY = 0.5f
                item.alpha = 0f
                item.springTo(SpringAnimation.SCALE_X, 1f, spatial)
                item.springTo(SpringAnimation.SCALE_Y, 1f, spatial)
                item.springTo(SpringAnimation.ALPHA, 1f, com.google.android.material.R.attr.motionSpringFastEffects)
            }
        }
    }

    /** The bar always checks one tab by itself; this leaves none checked. */
    private fun clearSelection(nav: BottomNavigationView) {
        nav.menu.setGroupCheckable(android.view.Menu.NONE, true, false)
        for (i in 0 until nav.menu.size()) nav.menu.getItem(i).isChecked = false
        nav.menu.setGroupCheckable(android.view.Menu.NONE, true, true)
    }

    private fun updateBadges(
        activity: Activity,
        nav: BottomNavigationView,
    ) {
        val grantedCount = ShizukuSettings.getLastGrantedAppCount()
        if (grantedCount > 0 && isTabShown(R.id.nav_apps)) {
            val badge = nav.getOrCreateBadge(R.id.nav_apps)
            badge.number = grantedCount
            badge.maxCharacterCount = 3
            badge.backgroundColor = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorError, 0xFFB3261E.toInt())
            badge.badgeTextColor = MaterialColors.getColor(activity, com.google.android.material.R.attr.colorOnError, Color.WHITE)
            badge.isVisible = true
        } else {
            nav.removeBadge(R.id.nav_apps)
        }

        // Settings never gets a dot: a stale server is already announced by the restart card on Home.
        nav.removeBadge(R.id.nav_settings)
    }

    private fun attachLongPressListeners(
        activity: Activity,
        nav: BottomNavigationView,
    ) {
        val activeTabs = getActiveTabs()
        activeTabs.forEach { tab ->
            val itemView = nav.findViewById<View>(tab.id) ?: return@forEach
            itemView.setOnLongClickListener { view ->
                HapticUtils.gestureThreshold(view)
                val popup = androidx.appcompat.widget.PopupMenu(activity, view, android.view.Gravity.TOP)
                popup.setForceShowIcon(true)
                // Shortcuts in group 0; "Customize" sits alone in group 1 below a divider.
                @Suppress("RestrictedApi")
                (popup.menu as? androidx.core.internal.view.SupportMenu)?.setGroupDividerEnabled(true)
                val shortcuts = tab.shortcuts
                shortcuts.forEachIndexed { i, sc ->
                    popup.menu.add(0, i, i, sc.titleRes).setIcon(sc.iconRes)
                }
                popup.menu.add(1, MENU_CUSTOMIZE, shortcuts.size, R.string.nav_customizer_title).setIcon(R.drawable.ic_edit_24)
                popup.setOnMenuItemClickListener { mi ->
                    if (mi.itemId == MENU_CUSTOMIZE) {
                        edit(activity)
                    } else {
                        shortcuts.getOrNull(mi.itemId)?.let { activity.startWithSceneTransition(Intent(activity, it.target)) }
                    }
                    true
                }
                popup.setOnDismissListener { if (pendingPopup === it) pendingPopup = null }
                pendingPopup = popup
                popup.show()
                true
            }
        }
    }

    private const val MENU_CUSTOMIZE = 999

    /** The long-press menu that's open, so sliding sideways can swap it for a tab drag. */
    private var pendingPopup: androidx.appcompat.widget.PopupMenu? = null

    private fun clearPendingPopup() {
        val popup = pendingPopup ?: return
        pendingPopup = null
        runCatching { popup.dismiss() }
    }

    /** Tab to give TalkBack focus to once the bar has been rebuilt after a move. */
    private var pendingA11yFocusKey: String? = null

    /** The bar's own icon for [res]: with the new icon set, outlined while idle and filled once selected. */
    @DrawableRes
    private fun barIcon(
        @DrawableRes res: Int,
    ): Int =
        af.shizuku.manager.settings.ExperimentalIcons
            .navTab(res)

    private fun attachSelectListener(
        activity: Activity,
        nav: BottomNavigationView,
        selected: Int,
    ) {
        // Tapping the current tab again pops nested settings sub-pages back to root and scrolls to top (M3 reselect).
        nav.setOnItemReselectedListener { item ->
            af.shizuku.manager.utils.HapticUtils
                .tap(nav)
            animateTabSelection(nav, item.itemId)
            if (activity is SettingsActivity && activity.supportFragmentManager.backStackEntryCount > 0) {
                activity.supportFragmentManager.popBackStack(
                    null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE,
                )
            }
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return@setOnItemReselectedListener
            findRecyclerView(content)?.smoothScrollToPosition(0)
            findNestedScrollView(content)?.smoothScrollTo(0, 0)
            findScrollView(content)?.smoothScrollTo(0, 0)
        }
        nav.setOnItemSelectedListener { item ->
            if (item.itemId != selected) {
                af.shizuku.manager.utils.HapticUtils
                    .segmentTick(nav)
                animateTabSelection(nav, item.itemId)
                applyLabels(nav, item.itemId, true)
                movePill(nav, item.itemId, true)
                navigate(activity, nav, item.itemId, selected)
                true
            } else {
                false
            }
        }
    }

    private fun animateTabSelection(
        nav: BottomNavigationView,
        itemId: Int,
        startAtMs: Long = 0L,
    ) {
        val itemView = nav.findViewById<View>(itemId) ?: return
        val iconView = itemView.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container) ?: itemView
        // Cancel any in-flight bounce or spring so rapid re-taps don't stack or jitter.
        iconView.cancelAllSprings()
        (iconView.getTag(R.id.tag_nav_bounce) as? android.animation.Animator)?.cancel()
        iconView.scaleX = 1f
        iconView.scaleY = 1f
        if (ShizukuSettings.getAnimationDurationScale() <= 0f) return
        // 1.0 -> 1.24 -> 0.88 -> 1.0 over 480 ms (30/30/40), the same bounce Obtainium+ uses.
        val sx =
            android.animation.PropertyValuesHolder.ofKeyframe(
                View.SCALE_X,
                android.animation.Keyframe.ofFloat(0f, 1f),
                android.animation.Keyframe.ofFloat(0.3f, 1.24f),
                android.animation.Keyframe.ofFloat(0.6f, 0.88f),
                android.animation.Keyframe.ofFloat(1f, 1f),
            )
        val sy =
            android.animation.PropertyValuesHolder.ofKeyframe(
                View.SCALE_Y,
                android.animation.Keyframe.ofFloat(0f, 1f),
                android.animation.Keyframe.ofFloat(0.3f, 1.24f),
                android.animation.Keyframe.ofFloat(0.6f, 0.88f),
                android.animation.Keyframe.ofFloat(1f, 1f),
            )
        val bounce =
            android.animation.ObjectAnimator.ofPropertyValuesHolder(iconView, sx, sy).apply {
                duration = 480
                interpolator = android.view.animation.PathInterpolator(0.42f, 0f, 0.58f, 1f)
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            iconView.scaleX = 1f
                            iconView.scaleY = 1f
                        }
                    },
                )
            }
        iconView.setTag(R.id.tag_nav_bounce, bounce)
        if (startAtMs > 0) bounce.currentPlayTime = startAtMs
        bounce.start()
    }

    private fun pillOf(nav: View): NavPillView? = (nav.parent as? ViewGroup)?.findViewById(R.id.floating_nav_pill)

    private fun setupPill(
        nav: BottomNavigationView,
        shape: com.google.android.material.shape.ShapeAppearanceModel,
        enabled: Boolean,
        color: Int,
    ) {
        val parent = nav.parent as? ViewGroup ?: return
        val existing = pillOf(nav)
        if (!enabled) {
            existing?.let { parent.removeView(it) }
            return
        }
        val pill =
            existing
                ?: NavPillView(nav.context).also {
                    it.id = R.id.floating_nav_pill
                    parent.addView(
                        it,
                        parent.indexOfChild(nav),
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                    )
                }
        pill.setStyle(color, shape)
    }

    /** Moves the stretchy pill under [itemId]'s icon area (the native indicator's bounds). */
    private fun movePill(
        nav: BottomNavigationView,
        itemId: Int,
        animate: Boolean,
        startAt: Float = 0f,
    ) {
        val pill = pillOf(nav) ?: return
        val item = nav.findViewById<View>(itemId) ?: return
        val box = item.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container) ?: item
        if (box.width == 0) return
        val r = android.graphics.Rect(0, 0, box.width, box.height)
        nav.offsetDescendantRectToMyCoords(box, r)
        // The icon container hugs the icon; the pill takes the bar's indicator size (what the
        // native indicator drew), centred on the icon, and never narrower than the container.
        val w = maxOf(nav.itemActiveIndicatorWidth, r.width()).toFloat()
        val h = maxOf(nav.itemActiveIndicatorHeight, r.height()).toFloat()
        val cx = r.exactCenterX()
        val cy = r.exactCenterY()
        pill.moveTo(cx - w / 2f, cx + w / 2f, cy - h / 2f, cy + h / 2f, animate, startAt)
    }

    /**
     * In "selected" label mode, fades the other tabs' labels out and centres their icons in the
     * bar (M3). Only drawn positions move: the layout, and so the bar and the label row, stays put.
     */
    private fun applyLabels(
        nav: BottomNavigationView,
        selectedId: Int,
        animate: Boolean,
    ) {
        val onlySelected = ShizukuSettings.getFloatingNavLabelMode() == "selected"
        val fade = if (animate && ShizukuSettings.getAnimationDurationScale() > 0f) 160L else 0L
        for (i in 0 until nav.menu.size()) {
            val id = nav.menu.getItem(i).itemId
            val item = nav.findViewById<View>(id) ?: continue
            val showLabel = !onlySelected || id == selectedId
            val target = if (showLabel) 1f else 0f
            placeIcon(nav, item, centered = !showLabel, duration = fade)
            for (labelId in intArrayOf(
                com.google.android.material.R.id.navigation_bar_item_small_label_view,
                com.google.android.material.R.id.navigation_bar_item_large_label_view,
            )) {
                val label = item.findViewById<View>(labelId) ?: continue
                label.animate().cancel()
                if (fade == 0L) {
                    label.alpha = target
                } else {
                    label
                        .animate()
                        .alpha(target)
                        .setDuration(fade)
                        .start()
                }
            }
        }
    }

    /** Slides a tab's icon to the middle of its slot, or back to its laid-out place above the label. */
    private fun placeIcon(
        nav: BottomNavigationView,
        item: View,
        centered: Boolean,
        duration: Long,
    ) {
        val icon = item.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container) ?: return
        var dx = 0f
        var dy = 0f
        if (centered && icon.width > 0) {
            // Layout bounds, so an icon that is already moved is not counted twice.
            val iconBox = android.graphics.Rect(0, 0, icon.width, icon.height)
            nav.offsetDescendantRectToMyCoords(icon, iconBox)
            val slot = android.graphics.Rect(0, 0, item.width, item.height)
            nav.offsetDescendantRectToMyCoords(item, slot)
            dx = slot.exactCenterX() - iconBox.exactCenterX()
            dy = nav.height / 2f - iconBox.exactCenterY()
        }
        if (icon.translationX == dx && icon.translationY == dy) return
        icon.animate().cancel()
        icon.setTag(R.id.tag_nav_icon_slide_end, android.os.SystemClock.uptimeMillis() + duration)
        if (duration == 0L) {
            icon.translationX = dx
            icon.translationY = dy
        } else {
            icon
                .animate()
                .translationX(dx)
                .translationY(dy)
                .setDuration(duration)
                .start()
        }
    }

    /** Recomputes icon places after a layout pass, letting a slide that is under way finish as one. */
    private fun replaceIcons(nav: BottomNavigationView) {
        val onlySelected = ShizukuSettings.getFloatingNavLabelMode() == "selected"
        val now = android.os.SystemClock.uptimeMillis()
        for (i in 0 until nav.menu.size()) {
            val id = nav.menu.getItem(i).itemId
            val item = nav.findViewById<View>(id) ?: continue
            val icon = item.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_container) ?: continue
            val slideEnd = icon.getTag(R.id.tag_nav_icon_slide_end) as? Long ?: 0L
            placeIcon(nav, item, onlySelected && !nav.menu.getItem(i).isChecked, (slideEnd - now).coerceAtLeast(0L))
        }
    }

    /**
     * One single-line label size for every tab, shrunk (to 10sp at most) until the longest title
     * fits its slot; below that the label ellipsizes. Keeps "Service Doctor" whole (#700).
     */
    private fun fitLabels(
        nav: BottomNavigationView,
        order: List<Int>,
    ) {
        if (ShizukuSettings.getFloatingNavLabelMode() == "unlabeled") return
        val dm = nav.resources.displayMetrics
        val base = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12f, dm)
        val floor = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 10f, dm)
        // Material gives the selected item more width than the unselected items. Size against
        // the narrowest real slot, or a long title such as "Service Doctor" only fits while
        // selected and gets ellipsized after switching to a narrower tab.
        val narrowestSlot =
            order
                .mapNotNull { id -> nav.findViewById<View>(id)?.width?.takeIf { it > 0 } }
                .minOrNull() ?: return
        val slot = narrowestSlot - (2 * 4 * dm.density)
        if (slot <= 0f) return
        val labelIds =
            intArrayOf(
                com.google.android.material.R.id.navigation_bar_item_small_label_view,
                com.google.android.material.R.id.navigation_bar_item_large_label_view,
            )
        val sample =
            order
                .asSequence()
                .mapNotNull { id -> nav.findViewById<View>(id)?.findViewById<android.widget.TextView>(labelIds[1]) }
                .firstOrNull() ?: return
        val paint = android.text.TextPaint(sample.paint).apply { textSize = base }
        var widest = 0f
        for (i in 0 until nav.menu.size()) {
            widest =
                maxOf(
                    widest,
                    paint.measureText(
                        nav.menu
                            .getItem(i)
                            .title
                            ?.toString()
                            .orEmpty(),
                    ),
                )
        }
        val size = NavIndicatorMath.fitTextSize(base, widest, slot, floor)
        for (id in order) {
            val item = nav.findViewById<View>(id) ?: continue
            for (labelId in labelIds) {
                (item.findViewById<View>(labelId) as? android.widget.TextView)?.apply {
                    maxLines = 1
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
                }
            }
        }
    }

    /**
     * Brings an autohidden bar back. A page swap inside one activity (settings sub-pages) can land
     * on a list too short to scroll, so nothing would ever slide the bar in again.
     */
    fun reveal(activity: Activity) {
        val bar = activity.findViewById<View>(R.id.floating_nav_root) ?: return
        // Keep watchScrolling's idea of "hidden" in step, or the next scroll-up thinks it's shown.
        val wasHidden = barStates[bar]?.hidden == true
        barStates[bar]?.hidden = false
        if (!wasHidden && bar.translationY == 0f && bar.alpha == 1f) return
        slideBar(bar, hide = false)
    }

    private class BarState {
        var hidden = false
    }

    private val barStates = java.util.WeakHashMap<View, BarState>()

    /** First appearance: rise and settle on M3 Expressive springs. Respects system animation scale. */
    private fun playEntrance(root: View) {
        val rise = 56 * root.resources.displayMetrics.density
        val startScale = if (isDocked()) 1f else 0.94f
        root.cancelAllSprings()
        root.alpha = 0f
        root.translationY = rise
        root.scaleX = startScale
        root.scaleY = startScale
        root.springTo(
            SpringAnimation.TRANSLATION_Y,
            0f,
            com.google.android.material.R.attr.motionSpringDefaultSpatial,
        )
        root.springTo(
            SpringAnimation.SCALE_X,
            1f,
            com.google.android.material.R.attr.motionSpringDefaultSpatial,
        )
        root.springTo(
            SpringAnimation.SCALE_Y,
            1f,
            com.google.android.material.R.attr.motionSpringDefaultSpatial,
        )
        root.springTo(
            SpringAnimation.ALPHA,
            1f,
            com.google.android.material.R.attr.motionSpringDefaultEffects,
        )
    }

    /** Observes scrolling to settle the bar into place at the base of the page and handle autohide. */
    private fun watchScrolling(
        content: ViewGroup,
        bar: View,
    ) {
        content.post {
            val st = BarState().also { barStates[bar] = it }
            var atBottom = false
            // No autohide with TalkBack: a bar that slides away under touch exploration is lost.
            val autohide =
                ShizukuSettings.isFloatingNavAutohideEnabled() &&
                    content.context
                        .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                        ?.isTouchExplorationEnabled != true

            findRecyclerView(content)?.addOnScrollListener(
                object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(
                        rv: RecyclerView,
                        dx: Int,
                        dy: Int,
                    ) {
                        val canScrollDown = rv.canScrollVertically(1)
                        if (!canScrollDown && !atBottom) {
                            atBottom = true
                            // Subtle haptic tick and settle into place at base
                            af.shizuku.manager.utils.HapticUtils
                                .segmentTick(bar)
                            if (st.hidden) {
                                st.hidden = false
                                slideBar(bar, hide = false)
                            }
                        } else if (canScrollDown && atBottom && dy < -12) {
                            // Re-arm only on a real scroll back up: canScrollVertically() flickers
                            // at the end of a fling and would replay the bounce + haptic tick.
                            atBottom = false
                        }

                        if (autohide) {
                            if (dy > 12 && !st.hidden && canScrollDown) {
                                st.hidden = true
                                slideBar(bar, hide = true)
                            } else if (dy < -12 && st.hidden) {
                                st.hidden = false
                                slideBar(bar, hide = false)
                            }
                        }
                    }
                },
            )
            findNestedScrollView(content)?.setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                    val dy = scrollY - oldScrollY
                    val canScrollDown = v.canScrollVertically(1)
                    if (!canScrollDown && !atBottom) {
                        atBottom = true
                        af.shizuku.manager.utils.HapticUtils
                            .segmentTick(bar)
                        if (st.hidden) {
                            st.hidden = false
                            slideBar(bar, hide = false)
                        }
                    } else if (canScrollDown && atBottom && dy < -12) {
                        atBottom = false
                    }

                    if (autohide) {
                        if (dy > 12 && !st.hidden && canScrollDown) {
                            st.hidden = true
                            slideBar(bar, hide = true)
                        } else if (dy < -12 && st.hidden) {
                            st.hidden = false
                            slideBar(bar, hide = false)
                        }
                    }
                },
            )
        }
    }

    private fun slideBar(
        bar: View,
        hide: Boolean,
    ) {
        if (hide && (bar.height == 0 || editor != null)) return
        val distance = bar.height + (bar.layoutParams as FrameLayout.LayoutParams).bottomMargin
        val duration = ShizukuSettings.scaledAnimationDuration(if (hide) 200 else 280)
        val interpolator =
            if (hide) {
                af.shizuku.manager.utils.MotionUtils.EMPHASIZED_ACCELERATE
            } else {
                af.shizuku.manager.utils.MotionUtils.EMPHASIZED_DECELERATE
            }
        val targetScale = if (hide && !isDocked()) 0.95f else 1f
        val spatialAttr =
            if (hide) {
                com.google.android.material.R.attr.motionSpringFastSpatial
            } else {
                com.google.android.material.R.attr.motionSpringDefaultSpatial
            }
        val effectsAttr = com.google.android.material.R.attr.motionSpringFastEffects
        bar.animate().cancel()
        bar.springTo(SpringAnimation.TRANSLATION_Y, if (hide) distance.toFloat() else 0f, spatialAttr)
        bar.springTo(SpringAnimation.SCALE_X, targetScale, spatialAttr)
        bar.springTo(SpringAnimation.SCALE_Y, targetScale, spatialAttr)
        bar.springTo(SpringAnimation.ALPHA, if (hide) 0f else 1f, effectsAttr)
        // A message sitting on the bar moves with it, on the same curve.
        af.shizuku.manager.app.SnackbarHelper
            .followBar(bar, hide, duration, interpolator)
    }

    private fun findRecyclerView(view: View): RecyclerView? {
        if (view is RecyclerView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findRecyclerView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findNestedScrollView(view: View): NestedScrollView? {
        if (view is NestedScrollView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findNestedScrollView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findScrollView(view: View): ScrollView? {
        if (view is ScrollView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findScrollView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    /** The bar's corner radius from the rounding settings, before the docked/capsule shapes. */
    private fun baseRadius(context: Context): Float {
        val density = context.resources.displayMetrics.density
        val global =
            when {
                !ShizukuSettings.isRoundedEdgesEnabled() -> 0f
                ShizukuSettings.isOneUiThemeEnabled() -> 36f
                else ->
                    af.shizuku.manager.utils.CornerScale
                        .dp(ShizukuSettings.getCornerRoundingOverride())
            }
        return af.shizuku.manager.utils.SurfaceStyles
            .cornerDp(af.shizuku.manager.utils.Surface.NAV_BAR, global) * density
    }

    /** The corner radius a message sitting on the bar uses, so the two read as one stack. */
    fun messageRadius(context: Context): Float {
        val density = context.resources.displayMetrics.density
        return when (getStyle()) {
            STYLE_CAPSULE -> 38f * density
            STYLE_COMPACT -> baseRadius(context).coerceAtMost(24f * density)
            STYLE_DOCKED -> baseRadius(context).coerceAtMost(28f * density)
            else -> baseRadius(context)
        }
    }

    /**
     * Extra dp a nav label needs beyond the 16dp line the bar heights assume. Measured with the
     * system font at the label's 12sp size, so it covers both font scale and OEM fonts whose
     * glyphs reach further below the baseline at 100% scale (HyperOS custom fonts, #700).
     */
    private fun labelLineGrowthDp(context: Context): Int {
        val dm = context.resources.displayMetrics
        val paint =
            android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = android.graphics.Typeface.DEFAULT
                textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12f, dm)
            }
        val fm = paint.fontMetricsInt
        val lineDp = (fm.bottom - fm.top) / dm.density
        return kotlin.math
            .ceil(lineDp - 16f)
            .toInt()
            .coerceAtLeast(0)
    }

    /** The bar's own height for a style, without the system navigation bar under a docked one. */
    private fun barHeightDp(
        context: Context,
        style: String,
        labelMode: String,
        flexible: Boolean,
    ): Int {
        val unlabeled = labelMode == "unlabeled"
        // Labels are one text line: when the system font is larger (or taller per line, like
        // some OEM fonts), a fixed height clips their descenders, so every labeled style grows
        // by how much taller the label's real line is than Roboto's 16dp. Unlabeled bars have no
        // text to protect.
        val labelGrowth = if (unlabeled) 0 else labelLineGrowthDp(context)
        return when (style) {
            STYLE_COMPACT -> if (unlabeled) 58 else 72 + labelGrowth
            STYLE_CAPSULE -> if (unlabeled) 60 else 74 + labelGrowth
            // M3 Expressive flexible navigation bar: 64dp, growing with the label's 16sp line at
            // larger text sizes so labels stay whole (the spec asks for that up to 200%).
            else ->
                when {
                    unlabeled -> 64
                    flexible -> 64 + labelGrowth
                    else -> 80 + labelGrowth
                }
        }
    }

    /**
     * Bottom padding a scrolling screen needs, on top of the system bar inset, so its last row can
     * scroll clear of the bar: the bar, the gap under a floating one, and some room to breathe.
     */
    fun contentClearancePx(context: Context): Int {
        val style = getStyle()
        val bar = barHeightDp(context, style, ShizukuSettings.getFloatingNavLabelMode(), ShizukuSettings.isExpressiveControlsPreviewEnabled())
        val gap = if (style == STYLE_DOCKED) 0 else BOTTOM_MARGIN_DP
        return ((bar + gap + 24) * context.resources.displayMetrics.density).toInt()
    }

    /** Whether the bar spans the screen width (a message then keeps its own width). */
    fun isDocked(): Boolean = getStyle() == STYLE_DOCKED

    private fun layoutBar(
        activity: Activity,
        root: View,
    ) {
        val density = activity.resources.displayMetrics.density
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val barStyle = getStyle()
        val width =
            when (barStyle) {
                // Docked: edge to edge along the bottom, like a classic navigation bar.
                STYLE_DOCKED -> screenWidth
                STYLE_COMPACT -> min((COMPACT_MAX_WIDTH_DP * density).toInt(), screenWidth - (2 * SIDE_MARGIN_DP * density).toInt())
                STYLE_CAPSULE -> min((330 * density).toInt(), screenWidth - (2 * 16 * density).toInt())
                else -> min((MAX_WIDTH_DP * density).toInt(), screenWidth - (2 * SIDE_MARGIN_DP * density).toInt())
            }
        val lp = root.layoutParams as FrameLayout.LayoutParams
        lp.width = width
        lp.gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
        root.layoutParams = lp

        // M3 Expressive card adaptation: Dynamic curvature and AMOLED+ true black
        val card = root as? MaterialCardView
        if (card != null) {
            card.radius = baseRadius(activity)

            val isNight = ResourceUtils.isNightMode(activity.resources.configuration)
            val isBlur =
                af.shizuku.manager.utils.SurfaceStyles
                    .navBarBlur()
            val primary = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorPrimary, 0xFF4285F4.toInt())
            val isAmoled =
                af.shizuku.manager.utils.SurfaceStyles
                    .navBarAmoled(isNight)

            // NEVER use opaque pitch black for the floating nav bar. A floating dock must look
            // like an elevated, frosted glass surface that floats cleanly above the content below.
            val baseSurface =
                if (isAmoled) {
                    ColorUtils.blendARGB(0xFF0F1115.toInt(), primary, 0.08f)
                } else if (isNight) {
                    // Refined dark glass: deep slate-charcoal subtly harmonized with the accent
                    ColorUtils.blendARGB(0xFF202227.toInt(), primary, 0.12f)
                } else {
                    // Refined light glass: luminous off-white subtly harmonized with the accent
                    ColorUtils.blendARGB(0xFFF6F7F9.toInt(), primary, 0.08f)
                }

            // A docked bar sits on the screen edge like a system navigation bar: opaque, so rows
            // scrolling under it and the gesture area don't show through as a smear.
            val docked = barStyle == STYLE_DOCKED
            val blurActive = isBlur && !docked && setupBlur(activity, root)
            // With real blur behind it the tint can be lighter; without, keep it denser so labels
            // stay legible over busy content.
            val alphaFraction =
                if (docked) {
                    1f
                } else if (blurActive) {
                    0.55f
                } else if (isAmoled) {
                    0.90f
                } else {
                    0.85f
                }
            val cardBg = ColorUtils.setAlphaComponent(baseSurface, (255 * alphaFraction).toInt())
            card.setCardBackgroundColor(cardBg)
            card.clipToOutline = true

            // Specular luminous glass rim
            val glassRim =
                if (isAmoled) {
                    Color.argb(85, 255, 255, 255)
                } else if (isNight) {
                    Color.argb(70, 255, 255, 255)
                } else {
                    Color.argb(120, 255, 255, 255)
                }
            card.strokeColor = glassRim
            // The rim would also run down the sides and along the screen edge on a docked bar.
            card.strokeWidth = if (docked) 0 else (1.0f * density).toInt()
            when (barStyle) {
                STYLE_DOCKED -> {
                    // Only the top corners round off; the bottom sits flush on the screen edge.
                    val top = card.radius.coerceAtMost(28f * density)
                    card.shapeAppearanceModel =
                        card.shapeAppearanceModel
                            .toBuilder()
                            .setTopLeftCornerSize(top)
                            .setTopRightCornerSize(top)
                            .setBottomLeftCornerSize(0f)
                            .setBottomRightCornerSize(0f)
                            .build()
                }
                STYLE_CAPSULE -> {
                    card.shapeAppearanceModel =
                        card.shapeAppearanceModel
                            .toBuilder()
                            .setAllCornerSizes(
                                com.google.android.material.shape
                                    .RelativeCornerSize(0.5f),
                            ).build()
                }
                STYLE_COMPACT -> {
                    val r = card.radius.coerceAtMost(24f * density)
                    card.shapeAppearanceModel =
                        card.shapeAppearanceModel
                            .toBuilder()
                            .setAllCornerSizes(r)
                            .build()
                }
                else -> {
                    // Pill is a huge fixed radius; a relative size stays a true pill at any height.
                    val pill = card.radius >= 900f * density
                    card.shapeAppearanceModel =
                        card.shapeAppearanceModel
                            .toBuilder()
                            .setAllCornerSizes(
                                if (pill) {
                                    com.google.android.material.shape
                                        .RelativeCornerSize(0.5f)
                                } else {
                                    com.google.android.material.shape
                                        .AbsoluteCornerSize(card.radius)
                                },
                            ).build()
                }
            }
            // No elevation: the shadow of a translucent card renders *through* its fill as a
            // dark band under the bar (the recurring "black bar"). The rim defines the edge.
            card.cardElevation = 0f

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                card.outlineAmbientShadowColor = Color.argb(30, 0, 0, 0)
                card.outlineSpotShadowColor = Color.argb(50, 0, 0, 0)
            }
        }

        val nav = root.findViewById<BottomNavigationView>(R.id.floating_nav)
        if (nav != null) {
            val labelMode = ShizukuSettings.getFloatingNavLabelMode()
            nav.labelVisibilityMode =
                when (labelMode) {
                    "labeled" -> com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_LABELED
                    "unlabeled" -> com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_UNLABELED
                    // "selected" is built from LABELED plus a fade, so the icon row and bar height never shift.
                    "selected" -> com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_LABELED
                    else -> com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_SELECTED
                }

            // M3 Expressive flexible navigation bar (preview): 64dp with labels, a 56x32 pill, and
            // icon beside label once the bar itself is medium-window wide. Screens are reopened
            // after the toggle, so the bar only needs this applied, never undone.
            val flexible = ShizukuSettings.isExpressiveControlsPreviewEnabled()
            if (flexible) {
                val horizontal = (root.layoutParams?.width ?: 0) >= (600 * density).toInt()
                nav.itemIconGravity =
                    if (horizontal) {
                        com.google.android.material.navigation.NavigationBarView.ITEM_ICON_GRAVITY_START
                    } else {
                        com.google.android.material.navigation.NavigationBarView.ITEM_ICON_GRAVITY_TOP
                    }
                if (!horizontal) {
                    nav.itemActiveIndicatorWidth = (56 * density).toInt()
                    nav.itemActiveIndicatorHeight = (32 * density).toInt()
                }
                nav.activeIndicatorLabelPadding = (4 * density).toInt()
                nav.setItemTextAppearanceActive(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                nav.setItemTextAppearanceInactive(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                nav.setHorizontalItemTextAppearanceActive(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                nav.setHorizontalItemTextAppearanceInactive(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            }

            val navLp = nav.layoutParams
            val desiredHeight = (barHeightDp(activity, barStyle, labelMode, flexible) * density).toInt()
            if (navLp != null && navLp.height != desiredHeight) {
                navLp.height = desiredHeight
                nav.layoutParams = navLp
            }

            if (flexible && (barStyle == STYLE_DOCKED || barStyle == STYLE_FLOATING)) {
                nav.itemPaddingTop = (6 * density).toInt()
                nav.itemPaddingBottom = (6 * density).toInt()
            } else if (barStyle == STYLE_COMPACT) {
                nav.itemPaddingTop = (2 * density).toInt()
                nav.itemPaddingBottom = (2 * density).toInt()
            } else {
                nav.itemPaddingTop = (4 * density).toInt()
                nav.itemPaddingBottom = (4 * density).toInt()
            }

            // Material 3 Expressive active indicator shape morphing
            val shapeStyle = ShizukuSettings.getShapeStyle()
            val indicatorShape =
                if (barStyle == STYLE_CAPSULE) {
                    com.google.android.material.shape.ShapeAppearanceModel
                        .builder()
                        .setAllCornerSizes(
                            com.google.android.material.shape
                                .RelativeCornerSize(0.5f),
                        ).build()
                } else {
                    when (shapeStyle) {
                        "squircle" ->
                            com.google.android.material.shape.ShapeAppearanceModel
                                .builder()
                                .setAllCornerSizes(16f * density)
                                .build()
                        "cut" ->
                            com.google.android.material.shape.ShapeAppearanceModel
                                .builder()
                                .setAllCorners(com.google.android.material.shape.CornerFamily.CUT, 10f * density)
                                .build()
                        "zen" ->
                            com.google.android.material.shape.ShapeAppearanceModel
                                .builder()
                                .setTopLeftCornerSize(
                                    com.google.android.material.shape
                                        .RelativeCornerSize(0.5f),
                                ).setBottomRightCornerSize(
                                    com.google.android.material.shape
                                        .RelativeCornerSize(0.5f),
                                ).setTopRightCornerSize(8f * density)
                                .setBottomLeftCornerSize(8f * density)
                                .build()
                        "classic" ->
                            com.google.android.material.shape.ShapeAppearanceModel
                                .builder()
                                .setAllCornerSizes(6f * density)
                                .build()
                        else ->
                            com.google.android.material.shape.ShapeAppearanceModel
                                .builder()
                                .setAllCornerSizes(
                                    com.google.android.material.shape
                                        .RelativeCornerSize(0.5f),
                                ).build()
                    }
                }
            nav.itemActiveIndicatorShapeAppearance = indicatorShape

            // The stretchy pill replaces the native indicator, except in the wide flexible layout
            // where the indicator wraps icon and label together.
            val wideFlexible = flexible && (root.layoutParams?.width ?: 0) >= (600 * density).toInt()
            setupPill(nav, indicatorShape, !wideFlexible, MaterialColors.getColor(activity, com.google.android.material.R.attr.colorSecondaryContainer, Color.GRAY))
            if (!flexible) {
                // Same size and weight selected or not, so a label never changes width on selection.
                nav.setItemTextAppearanceActive(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                nav.setItemTextAppearanceInactive(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            }

            // M3 navigation bar roles: secondaryContainer indicator, onSecondaryContainer active
            // icon, secondary active label, onSurfaceVariant inactive (was primary at 22-35% alpha).
            fun role(attr: Int) = MaterialColors.getColor(activity, attr, Color.GRAY)
            val inactive = role(com.google.android.material.R.attr.colorOnSurfaceVariant)
            val checked = intArrayOf(android.R.attr.state_checked)
            nav.itemActiveIndicatorColor =
                if (pillOf(nav) != null) {
                    ColorStateList.valueOf(Color.TRANSPARENT)
                } else {
                    ColorStateList.valueOf(role(com.google.android.material.R.attr.colorSecondaryContainer))
                }
            nav.itemIconTintList =
                ColorStateList(
                    arrayOf(checked, intArrayOf()),
                    intArrayOf(role(com.google.android.material.R.attr.colorOnSecondaryContainer), inactive),
                )
            nav.itemTextColor =
                ColorStateList(
                    arrayOf(checked, intArrayOf()),
                    intArrayOf(role(com.google.android.material.R.attr.colorSecondary), inactive),
                )
        }

        // BottomNavigationView also pads itself by the system navigation area. Inside our fixed
        // height that squeezed the icons up and cut the labels off (#700), and the card below
        // already makes room for it. The padding*SystemWindowInsets attributes don't turn it off.
        ViewCompat.setOnApplyWindowInsetsListener(root.findViewById(R.id.floating_nav)) { _, insets -> insets }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            // Read the root insets: a parent may already have consumed the ones dispatched to us.
            val rootInsets = ViewCompat.getRootWindowInsets(v) ?: insets
            val bottom = rootInsets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            val imeVisible = rootInsets.isVisible(WindowInsetsCompat.Type.ime())
            val params = v.layoutParams as FrameLayout.LayoutParams
            val docked = getStyle() == STYLE_DOCKED
            // Docked sits on the screen edge and pads its content above the gesture/nav bar;
            // floating styles hover above it with a margin.
            val editing = editorFor(activity)
            editing?.bottomInset = bottom
            val margin =
                when {
                    editing != null -> editing.barMargin
                    docked -> 0
                    else -> bottom + (BOTTOM_MARGIN_DP * density).toInt()
                }
            (v as? MaterialCardView)?.setContentPadding(0, 0, 0, if (docked && editing == null) bottom else 0)
            if (params.bottomMargin != margin) {
                // Editing lifts the bar and lets it down again; any other change just applies.
                if (v.isLaidOut && (editing != null || liftedForEdit)) glideToNewPlace(v)
                liftedForEdit = editing != null
                params.bottomMargin = margin
                v.layoutParams = params
            }
            v.visibility = if (imeVisible) View.GONE else View.VISIBLE
            insets
        }
    }

    private var liftedForEdit = false

    private fun glideToNewPlace(bar: View) {
        val before = bar.y
        bar.doOnNextLayout {
            it.translationY = before - it.top
            it.springTo(SpringAnimation.TRANSLATION_Y, 0f, com.google.android.material.R.attr.motionSpringDefaultSpatial)
        }
    }

    private fun updateEditModeVisuals(
        activity: Activity,
        root: View,
    ) {
        val card = root as? MaterialCardView ?: return
        val nav = root.findViewById<BottomNavigationView>(R.id.floating_nav) ?: return
        val density = activity.resources.displayMetrics.density
        val isNight = ResourceUtils.isNightMode(activity.resources.configuration)
        val isAmoled =
            af.shizuku.manager.utils.SurfaceStyles
                .navBarAmoled(isNight)
        val primary = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorPrimary, 0xFF4285F4.toInt())

        val glassRim =
            if (isAmoled) {
                Color.argb(85, 255, 255, 255)
            } else if (isNight) {
                Color.argb(70, 255, 255, 255)
            } else {
                Color.argb(120, 255, 255, 255)
            }

        val isHome = activity is MainActivity || activity is HomeActivity
        val inEditMode = editorFor(activity) != null || (isHome && af.shizuku.manager.home.HomeEditMode.isActive)

        if (inEditMode) {
            card.strokeColor = primary
            card.strokeWidth = (2.0f * density).toInt()
            if (editorFor(activity) == null) {
                card.setOnClickListener {
                    HapticUtils.tap(card)
                    edit(activity)
                }
            } else {
                // Only the tabs do something now; a tappable bar around them reads as one more tab.
                card.setOnClickListener(null)
                card.isClickable = false
                // The page showing through competes with the tabs being moved.
                card.setCardBackgroundColor(ColorUtils.setAlphaComponent(card.cardBackgroundColor.defaultColor, 255))
            }
        } else {
            card.strokeColor = glassRim
            card.strokeWidth = (1.0f * density).toInt()
            card.setOnClickListener(null)
            // Clearing the listener still marks the card clickable, which gave TalkBack a dead stop
            // the size of the whole bar. BottomNavigationView already keeps stray touches (#41).
            card.isClickable = false
        }

        bindDraggableTabs(activity, nav, inEditMode)
    }

    /**
     * Reordering tabs by dragging them along the bar. In Home edit mode a tab drags as soon as it
     * moves (a tap starts editing the bar); while the bar is edited it can also be dragged off, and
     * a tap opens its menu; anywhere else, long-press a tab and slide sideways - the
     * quick-actions menu closes and the tab follows the finger.
     */
    private fun bindDraggableTabs(
        activity: Activity,
        nav: BottomNavigationView,
        inEditMode: Boolean,
    ) {
        val slop =
            android.view.ViewConfiguration
                .get(activity)
                .scaledTouchSlop
        getActiveTabs().forEach { tab ->
            val itemView = nav.findViewById<View>(tab.id) ?: return@forEach
            var downX = 0f
            var downY = 0f
            var drag: TabDrag? = null

            fun startDrag(
                v: View,
                event: android.view.MotionEvent,
            ) {
                pendingPopup?.dismiss()
                pendingPopup = null
                v.parent?.requestDisallowInterceptTouchEvent(true)
                // The item saw the down; cancel it so it doesn't stay pressed or fire a click.
                android.view.MotionEvent.obtain(event).also {
                    it.action = android.view.MotionEvent.ACTION_CANCEL
                    v.onTouchEvent(it)
                    it.recycle()
                }
                drag = TabDrag(activity, v, tab.key, editorFor(activity)).also { it.start(downX, downY) }
            }

            installTabA11y(activity, nav, tab, itemView, inEditMode)
            itemView.setOnKeyListener { v, code, event ->
                val editing = editorFor(activity) ?: return@setOnKeyListener false
                onEditKey(editing, tab, v, code, event)
            }

            itemView.setOnTouchListener { v, event ->
                val barEditor = editorFor(activity)
                val editing = barEditor != null || (inEditMode && af.shizuku.manager.home.HomeEditMode.isActive)
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        drag = null
                        // Edit mode owns the gesture outright; otherwise let tap and long-press work.
                        if (editing) v.parent?.requestDisallowInterceptTouchEvent(true)
                        editing
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val armed = editing || pendingPopup != null
                        val dx = event.rawX - downX
                        // Off the bar is a way out only while it is edited; elsewhere up and down mean nothing.
                        val moved = if (barEditor != null) kotlin.math.hypot(dx, event.rawY - downY) else kotlin.math.abs(dx)
                        if (drag == null && armed && moved > slop) startDrag(v, event)
                        drag?.move(event.rawX, event.rawY)
                        drag != null || editing
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        val d = drag
                        drag = null
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        when {
                            d != null -> {
                                d.end(commit = event.actionMasked == android.view.MotionEvent.ACTION_UP)
                                true
                            }
                            editing -> {
                                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                                    HapticUtils.tap(v)
                                    if (barEditor != null) onEditTap(barEditor, tab, v) else edit(activity)
                                }
                                true
                            }
                            else -> false
                        }
                    }
                    else -> editing
                }
            }
        }
    }

    /** A tap while editing: finishes a swap, or offers what dragging does. */
    private fun onEditTap(
        editor: NavBarEditor,
        tab: TabSpec,
        anchor: View,
    ) {
        if (editor.replaceWith(tab.key)) return
        val index = editor.state.keys.indexOf(tab.key)
        if (index < 0) return
        val rtl = anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = index + if (rtl) 1 else -1
        val right = index + if (rtl) -1 else 1
        val popup = androidx.appcompat.widget.PopupMenu(editor.activity, anchor, android.view.Gravity.TOP)
        popup.menu.add(0, 0, 0, R.string.nav_tab_move_left).isEnabled = left in editor.state.keys.indices
        popup.menu.add(0, 1, 1, R.string.nav_tab_move_right).isEnabled = right in editor.state.keys.indices
        popup.menu.add(0, 2, 2, editor.activity.getString(R.string.nav_edit_cd_remove_tab, editor.nameOf(tab.key))).isEnabled =
            editor.state.canRemove
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> editor.move(index, left)
                1 -> editor.move(index, right)
                else -> editor.remove(tab.key)
            }
            true
        }
        popup.show()
    }

    /** Alt+arrow moves the focused tab, Delete takes it off the bar. */
    private fun onEditKey(
        editor: NavBarEditor,
        tab: TabSpec,
        view: View,
        code: Int,
        event: android.view.KeyEvent,
    ): Boolean {
        val left = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT
        val arrow = event.isAltPressed && (left || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        val delete = code == android.view.KeyEvent.KEYCODE_FORWARD_DEL || code == android.view.KeyEvent.KEYCODE_DEL
        val confirm =
            code == android.view.KeyEvent.KEYCODE_ENTER ||
                code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER ||
                code == android.view.KeyEvent.KEYCODE_DPAD_CENTER
        if (confirm) {
            // The bar's own click would switch tabs instead.
            if (event.action == android.view.KeyEvent.ACTION_UP) onEditTap(editor, tab, view)
            return true
        }
        if (!arrow && !delete) return false
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return true
        if (delete) {
            editor.remove(tab.key)
        } else {
            moveTab(editor.activity, tab, if (left == (view.layoutDirection != View.LAYOUT_DIRECTION_RTL)) -1 else 1)
        }
        // Handled at the ends too, or the arrow would move the focus instead.
        return true
    }

    /**
     * TalkBack/switch access can't drag: offer Move left / Move right on each tab, label the
     * long-press as "Shortcuts", and (in Home edit mode) make a plain click start editing the bar.
     */
    private fun installTabA11y(
        activity: Activity,
        nav: BottomNavigationView,
        tab: TabSpec,
        itemView: View,
        inEditMode: Boolean,
    ) {
        fun editing() = editorFor(activity) != null || (inEditMode && af.shizuku.manager.home.HomeEditMode.isActive)

        fun clickLabel(ctx: Context): String {
            val state = editorFor(activity)?.state
            return when {
                state == null -> ctx.getString(R.string.nav_customizer_title)
                state.pendingReplace != null -> ctx.getString(R.string.nav_edit_replace_action, ctx.getString(tab.titleRes))
                else -> ctx.getString(R.string.nav_edit_options)
            }
        }

        fun indexOfTab() = getActiveTabs().indexOfFirst { it.key == tab.key }

        fun step(left: Boolean): Int = if (left == (nav.layoutDirection != View.LAYOUT_DIRECTION_RTL)) -1 else 1
        // The tab is announced and tapped as one node (its contentDescription is the title). The
        // inner label TextViews would be a second node with the same text whose bounds can drift
        // from the tab's own (a "Home" node reported at the bar centre, on top of the middle tab),
        // so a text tap landed on the wrong tab. Hide them; the tab node carries the label.
        nav.menu
            .findItem(tab.id)
            ?.title
            ?.let { itemView.contentDescription = it }
        for (labelId in intArrayOf(
            com.google.android.material.R.id.navigation_bar_item_small_label_view,
            com.google.android.material.R.id.navigation_bar_item_large_label_view,
        )) {
            itemView.findViewById<View>(labelId)?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        ViewCompat.setAccessibilityDelegate(
            itemView,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    val ctx = host.context
                    if (editing()) {
                        info.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK)
                        info.addAction(
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                AccessibilityNodeInfoCompat.ACTION_CLICK,
                                clickLabel(ctx),
                            ),
                        )
                        if (editorFor(activity)?.state?.canRemove == true) {
                            info.addAction(
                                AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                    AccessibilityNodeInfoCompat.ACTION_DISMISS,
                                    ctx.getString(R.string.nav_edit_cd_remove_tab, ctx.getString(tab.titleRes)),
                                ),
                            )
                        }
                    } else {
                        info.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK)
                        info.addAction(
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK,
                                ctx.getString(R.string.nav_tab_shortcuts_action),
                            ),
                        )
                    }
                    val index = indexOfTab()
                    val last = getActiveTabs().size - 1
                    if (index >= 0) {
                        if (index + step(true) in 0..last) {
                            info.addAction(
                                AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                    R.id.action_move_card_up,
                                    ctx.getString(R.string.nav_tab_move_left),
                                ),
                            )
                        }
                        if (index + step(false) in 0..last) {
                            info.addAction(
                                AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                    R.id.action_move_card_down,
                                    ctx.getString(R.string.nav_tab_move_right),
                                ),
                            )
                        }
                    }
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: Bundle?,
                ): Boolean {
                    when (action) {
                        R.id.action_move_card_up -> return moveTab(activity, tab, step(true))
                        R.id.action_move_card_down -> return moveTab(activity, tab, step(false))
                        AccessibilityNodeInfoCompat.ACTION_CLICK ->
                            if (editing()) {
                                val barEditor = editorFor(activity)
                                if (barEditor != null) onEditTap(barEditor, tab, host) else edit(activity)
                                return true
                            }
                        AccessibilityNodeInfoCompat.ACTION_DISMISS ->
                            editorFor(activity)?.let {
                                it.remove(tab.key)
                                return true
                            }
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            },
        )
    }

    /** Moves [tab] one slot (accessibility path); the prefs listener rebuilds the bar. */
    private fun moveTab(
        activity: Activity,
        tab: TabSpec,
        delta: Int,
    ): Boolean {
        val keys = getActiveTabs().map { it.key }.toMutableList()
        val from = keys.indexOf(tab.key)
        val to = from + delta
        if (from < 0 || to !in keys.indices) return false
        keys.add(to, keys.removeAt(from))
        pendingA11yFocusKey = tab.key
        val barEditor = editorFor(activity)
        if (barEditor != null) barEditor.move(from, to) else setActiveTabOrder(keys)
        return true
    }

    /** After a rebuild, puts TalkBack focus back on the moved tab and says where it landed. */
    private fun restoreA11yFocus(nav: BottomNavigationView) {
        val key = pendingA11yFocusKey ?: return
        pendingA11yFocusKey = null
        val tab = tabForKey(key) ?: return
        val position = getActiveTabs().indexOfFirst { it.key == key } + 1
        if (position <= 0) return
        val total = getActiveTabs().size
        nav.post {
            val view = nav.findViewById<View>(tab.id) ?: return@post
            if (!view.isInTouchMode) view.requestFocus()
            view.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null)
            @Suppress("DEPRECATION")
            view.announceForAccessibility(
                nav.context.getString(R.string.nav_tab_moved_announcement, nav.context.getString(tab.titleRes), position, total),
            )
        }
    }

    /**
     * One tab being dragged: it lifts and follows the finger, its neighbours slide over to make
     * room, and the order is saved on release. Saving mid-gesture would rebuild the menu views
     * under the finger and cancel the drag after the first swap.
     *
     * With an [editor] the tab can leave the bar too. The bar clips its children, so a picture of
     * the tab follows the finger above everything while the tab itself waits, invisible, in its slot.
     */
    private class TabDrag(
        private val activity: Activity,
        private val dragged: View,
        private val key: String,
        private val editor: NavBarEditor?,
    ) {
        private val items = (dragged.parent as ViewGroup).let { p -> (0 until p.childCount).map { p.getChildAt(it) } }
        private val from = items.indexOf(dragged)
        private val keysAtStart = editor?.state?.keys
        private var target = from
        private var startX = 0f
        private var startY = 0f
        private var off = false
        private val picture: View? = if (editor != null) takePicture() else null
        private val lifted: View = picture ?: dragged

        private val spatial = com.google.android.material.R.attr.motionSpringFastSpatial
        private val effects = com.google.android.material.R.attr.motionSpringFastEffects

        private fun takePicture(): View? {
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
            if (dragged.width == 0 || dragged.height == 0) return null
            val here = IntArray(2).also { content.getLocationInWindow(it) }
            val tab = IntArray(2).also { dragged.getLocationInWindow(it) }
            val view = android.widget.ImageView(activity)
            view.setImageBitmap(dragged.drawToBitmap())
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val lp = FrameLayout.LayoutParams(dragged.width, dragged.height, android.view.Gravity.TOP or android.view.Gravity.LEFT)
            lp.leftMargin = tab[0] - here[0]
            lp.topMargin = tab[1] - here[1]
            content.addView(view, lp)
            dragged.alpha = 0f
            return view
        }

        fun start(
            rawX: Float,
            rawY: Float,
        ) {
            startX = rawX
            startY = rawY
            HapticUtils.gestureStart(dragged)
            dragged.translationZ = 8 * activity.resources.displayMetrics.density
            lifted.springTo(SpringAnimation.SCALE_X, 1.12f, spatial)
            lifted.springTo(SpringAnimation.SCALE_Y, 1.12f, spatial)
        }

        fun move(
            rawX: Float,
            rawY: Float,
        ) {
            if (from < 0) return
            val minDx = (items.first().left - dragged.left).toFloat()
            val maxDx = (items.last().left - dragged.left).toFloat()
            val dx = (rawX - startX).coerceIn(minDx, maxDx)
            // The dragged tab follows the finger directly; only the neighbours are sprung.
            if (picture == null) {
                lifted.translationX = dx
            } else {
                lifted.translationX = rawX - startX
                lifted.translationY = rawY - startY
                setOff(kotlin.math.abs(rawY - startY) > OFF_BAR_FRACTION * dragged.height)
            }
            val center = dragged.left + dragged.width / 2f + dx
            val slot =
                if (off) from else items.indexOfFirst { center >= it.left && center < it.right }.takeIf { it >= 0 } ?: return
            if (slot == target) return
            target = slot
            HapticUtils.segmentTick(dragged)
            items.forEachIndexed { i, item ->
                if (item === dragged) return@forEachIndexed
                val shift =
                    when {
                        i in (from + 1)..target -> -dragged.width
                        i in target until from -> dragged.width
                        else -> 0
                    }
                item.springTo(SpringAnimation.TRANSLATION_X, shift.toFloat(), spatial)
            }
        }

        private fun setOff(now: Boolean) {
            if (editor == null || now == off) return
            off = now
            if (now) HapticUtils.gestureThreshold(dragged) else HapticUtils.gestureThresholdRelease(dragged)
            editor.dragHint =
                when {
                    !now -> NavBarEditor.DragHint.NONE
                    editor.state.canRemove -> NavBarEditor.DragHint.LET_GO
                    else -> NavBarEditor.DragHint.MIN_TABS
                }
            lifted.springTo(SpringAnimation.ALPHA, if (now && editor.state.canRemove) 0.6f else 1f, effects)
        }

        fun end(commit: Boolean) {
            HapticUtils.gestureEnd(dragged)
            editor?.dragHint = NavBarEditor.DragHint.NONE
            if (commit && off && editor != null && editor.state.canRemove) {
                // It shrinks away where it was let go while the bar closes the gap.
                lifted.springTo(SpringAnimation.SCALE_X, 0.4f, effects)
                lifted.springTo(SpringAnimation.SCALE_Y, 0.4f, effects)
                lifted.springTo(SpringAnimation.ALPHA, 0f, effects) { dropPicture() }
                dragged.translationZ = 0f
                editor.remove(key)
                return
            }
            val moved = commit && from >= 0 && target != from
            val settleX = if (moved) (items[target].left - dragged.left).toFloat() else 0f
            if (!moved) {
                items.forEach { if (it !== dragged) it.springTo(SpringAnimation.TRANSLATION_X, 0f, spatial) }
            }
            lifted.springTo(SpringAnimation.SCALE_X, 1f, spatial)
            lifted.springTo(SpringAnimation.SCALE_Y, 1f, spatial)
            if (picture != null) {
                lifted.springTo(SpringAnimation.ALPHA, 1f, effects)
                lifted.springTo(SpringAnimation.TRANSLATION_Y, 0f, spatial)
            }
            // Settle into the slot, then save: rebuilding the menu earlier would cancel the animation.
            lifted.springTo(SpringAnimation.TRANSLATION_X, settleX, spatial) { finish(moved) }
        }

        private fun dropPicture() {
            val view = picture ?: return
            view.cancelAllSprings()
            (view.parent as? ViewGroup)?.removeView(view)
        }

        private fun finish(moved: Boolean) {
            items.forEach {
                it.cancelAllSprings()
                it.translationX = 0f
            }
            dropPicture()
            dragged.alpha = 1f
            dragged.translationZ = 0f
            dragged.scaleX = 1f
            dragged.scaleY = 1f
            if (!moved) return
            if (editor != null) {
                // Undo while the tab was still settling: these positions are about another order.
                if (editor.state.keys != keysAtStart) return
                tabsAlreadyInPlace = true
                editor.move(from, target)
                tabsAlreadyInPlace = false
                return
            }
            val keys = getActiveTabs().map { it.key }.toMutableList()
            if (from !in keys.indices || target !in keys.indices) return
            keys.add(target, keys.removeAt(from))
            // The prefs listener rebuilds the bar in the new order.
            setActiveTabOrder(keys)
        }
    }

    /** How far off the bar, in bar heights, a tab must be dragged to come off. */
    private const val OFF_BAR_FRACTION = 0.75f

    private fun navigate(
        activity: Activity,
        nav: BottomNavigationView,
        itemId: Int,
        fromItem: Int,
    ) {
        val target = targetFor(itemId) ?: return
        val intent = Intent(activity, target)
        // The windows only crossfade; the page slides inside its own, see TabSwitchMotion.
        TabSwitchMotion.begin(fromItem, itemId, pillOf(nav))
        activity.findViewById<ViewGroup>(android.R.id.content)?.let {
            TabSwitchMotion.slideOut(it, TabSwitchMotion.direction(currentOrder(), fromItem, itemId))
        }
        // Animations off: no window animation at all, the next tab simply appears.
        val animated = ShizukuSettings.getAnimationDurationScale() > 0f
        val enter = if (animated) R.anim.floating_nav_fade_in else 0
        val exit = if (animated) R.anim.floating_nav_hold else 0
        if (itemId == R.id.nav_home) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // Going Home closes this page, and the system may play that instead of an opening.
            TabSwitchMotion.applyCloseFade(activity)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching {
            activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, enter, exit).toBundle())
        }.onFailure {
            Timber.tag(TAG).w(it, "Floating nav navigation failed")
            activity.startActivity(intent)
        }
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, enter, exit)
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enter, exit)
        }
    }

    /**
     * Lets lists scroll their last row clear of the bar. Scrollables already padded at least that
     * much (the settings list reserves its own clearance) are left alone.
     */

    /**
     * Points the bar's BlurView at the screen's BlurTarget. Returns false (plain translucent card)
     * below API 31 - BlurView's pre-RenderEffect paths (OpenGL on API 29-30, RenderScript below)
     * snapshot on the UI thread and are too costly for an always-visible bar - or when the screen
     * wasn't wrapped (setting turned on after the screen was created).
     */
    private fun setupBlur(
        activity: Activity,
        root: View,
    ): Boolean {
        val blurView = root.findViewById<eightbitlab.com.blurview.BlurView>(R.id.floating_nav_blur) ?: return false
        val target =
            (activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? eightbitlab.com.blurview.BlurTarget)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || target == null) {
            blurView.setBlurEnabled(false)
            return false
        }
        return runCatching {
            blurView
                .setupWith(target)
                .setFrameClearDrawable(activity.window.decorView.background)
                .setBlurRadius(24f)
            blurView.setBlurEnabled(true)
            true
        }.getOrElse {
            Timber.w(it, "floating nav blur unavailable")
            blurView.setBlurEnabled(false)
            false
        }
    }

    /**
     * Wraps the screen's content in a BlurTarget so the bar can blur what's behind it. Runs in
     * onActivityPostCreated - after setContentView, before the window attaches - so no view
     * (notably a ComposeView) is ever detached and loses its composition.
     */
    private fun wrapInBlurTarget(activity: Activity) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        if (!isEnabled() ||
            !af.shizuku.manager.utils.SurfaceStyles
                .navBarBlur() ||
            itemFor(activity) == null
        ) {
            return
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (content.isAttachedToWindow || content.getChildAt(0) is eightbitlab.com.blurview.BlurTarget) return
        val children = (0 until content.childCount).map { content.getChildAt(it) }
        val target = eightbitlab.com.blurview.BlurTarget(activity)
        children.forEach { child ->
            val lp = child.layoutParams
            content.removeView(child)
            target.addView(child, lp)
        }
        content.addView(
            target,
            0,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    private fun reserveSpace(
        content: ViewGroup,
        bar: View,
    ) {
        if (bar.height == 0) return
        val needed =
            bar.height +
                (bar.layoutParams as FrameLayout.LayoutParams).bottomMargin +
                (24 * bar.resources.displayMetrics.density).toInt()

        fun visit(view: View) {
            if (view === bar) return
            val scrollable = view is RecyclerView || view is NestedScrollView || view is ScrollView || view is AbsListView
            if (scrollable && view.paddingBottom < needed) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, needed)
                if (view is ViewGroup) view.clipToPadding = false
            }
            if (!scrollable && view is ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        visit(content)
    }

    override fun onActivityResumed(activity: Activity) {
        current = java.lang.ref.WeakReference(activity)
        if (itemFor(activity) != null) activity.findViewById<ViewGroup>(android.R.id.content)?.let { TabSwitchMotion.reset(it) }
        sync(activity, resumed = true)
        interruptedEdit?.let { (screen, state) ->
            interruptedEdit = null
            if (screen == activity.javaClass) activity.window.decorView.post { startEditing(activity, state) }
        }
    }

    override fun onActivityPaused(activity: Activity) {
        // The open shortcut menu holds this activity; don't keep it (or an armed drag) past a pause.
        clearPendingPopup()
        TabSwitchMotion.onPaused(activity, itemFor(activity))
        if (current?.get() === activity) current = null
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        activity.window?.decorView?.post {
            if (!activity.isFinishing && !activity.isDestroyed) {
                sync(activity)
            }
        }
    }

    override fun onActivityPostCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        runCatching { wrapInBlurTarget(activity) }.onFailure { Timber.w(it, "BlurTarget wrap failed") }
    }

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        if (itemFor(activity) == null) return
        activity.findViewById<ViewGroup>(android.R.id.content)?.let { TabSwitchMotion.reset(it) }
    }

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        clearPendingPopup()
        editorFor(activity)?.let {
            if (activity.isChangingConfigurations) interruptedEdit = activity.javaClass to it.state
            activity.findViewById<BottomNavigationView>(R.id.floating_nav)?.let { nav -> wiggle(nav, false) }
            editor = null
        }
        if (current?.get() === activity) current = null
    }
}
