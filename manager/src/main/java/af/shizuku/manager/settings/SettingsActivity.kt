package af.shizuku.manager.settings

import af.shizuku.core.ui.AppActivity
import af.shizuku.manager.R
import af.shizuku.manager.settings.compose.SettingsScreen
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.*
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat

@OptIn(ExperimentalMaterial3Api::class)
open class SettingsActivity :
    AppActivity(),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
    companion object {
        private const val STATE_LAYOUT_EDITING = "layout_editing"
        const val EXTRA_INITIAL_FRAGMENT = "extra_initial_fragment"
        private const val EXTRA_BACK_TO_CALLER = "extra_back_to_caller"

        fun openPlugins(context: android.content.Context) {
            val intent =
                android.content.Intent(context, SettingsActivity::class.java).apply {
                    putExtra(EXTRA_INITIAL_FRAGMENT, PluginsSettingsFragment::class.java.name)
                }
            if (context !is android.app.Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun openSentryPlugin(context: android.content.Context) {
            val intent =
                android.content.Intent(context, SettingsActivity::class.java).apply {
                    putExtra(EXTRA_INITIAL_FRAGMENT, SentryPluginSettingsFragment::class.java.name)
                }
            if (context !is android.app.Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun openExperimentalModules(context: android.content.Context) =
            openAt(context, af.shizuku.manager.ShizukuSettings.Keys.KEY_EXPERIMENTAL_MODULES_PLUGINS)

        /**
         * Opens the page that holds the setting [key], scrolled to it and highlighted.
         *
         * @param backToCaller Back returns to where the user came from instead of the front page of Settings
         */
        fun openAt(
            context: android.content.Context,
            key: String,
            backToCaller: Boolean = false,
        ) {
            val intent =
                android.content.Intent(context, SettingsActivity::class.java).apply {
                    putExtra("highlight_key", key)
                    putExtra(EXTRA_BACK_TO_CALLER, backToCaller)
                }
            if (context.asActivityOrNull() == null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        /** Dialogs and themed views wrap the activity, which a plain `is Activity` check misses. */
        private fun android.content.Context.asActivityOrNull(): android.app.Activity? =
            generateSequence(this) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>()
                .firstOrNull()
    }

    private var currentTitle by mutableStateOf("")
    private var searchResults by mutableStateOf<List<SettingsSearchEngine.SettingItem>>(emptyList())
    var themeVersion by mutableStateOf(0)
    private var isOneUi by mutableStateOf(
        af.shizuku.manager.ShizukuSettings
            .isOneUiThemeEnabled(),
    )
    private var isOneHanded by mutableStateOf(
        af.shizuku.manager.ShizukuSettings
            .isOneHandedModeEnabled(),
    )

    private val exportLayout =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .CreateDocument("application/json"),
        ) { uri ->
            if (uri != null) SettingsLayoutFiles.export(this, uri)
        }
    private val importLayout =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .OpenDocument(),
        ) { uri ->
            if (uri != null) SettingsLayoutFiles.import(this, uri) { currentSettingsFragment()?.rebuildPreferences() }
        }

    private val prefsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == af.shizuku.manager.ShizukuSettings.Keys.KEY_ONEUI_THEME ||
                key == af.shizuku.manager.ShizukuSettings.Keys.KEY_ONE_HANDED_MODE
            ) {
                isOneUi =
                    af.shizuku.manager.ShizukuSettings
                        .isOneUiThemeEnabled()
                isOneHanded =
                    af.shizuku.manager.ShizukuSettings
                        .isOneHandedModeEnabled()
                themeVersion++
            }
        }

    private var preferenceScrollState: TopAppBarState? = null

    /** True while the experimental in-place layout editor is active. Read by each page as it appears. */
    var layoutEditing by mutableStateOf(false)
        private set

    private fun currentSettingsFragment() = supportFragmentManager.findFragmentById(R.id.fragment_container) as? BaseSettingsFragment

    private fun toggleLayoutEditing() {
        layoutEditing = !layoutEditing
        currentSettingsFragment()?.setLayoutEditing(layoutEditing)
        if (layoutEditing) {
            android.widget.Toast
                .makeText(this, R.string.settings_layout_editing_hint, android.widget.Toast.LENGTH_LONG)
                .show()
        }
    }

    private fun confirmResetLayout() {
        androidx.appcompat.app.AlertDialog
            .Builder(this)
            .setMessage(R.string.settings_layout_reset_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.settings_layout_menu_reset) { _, _ ->
                // Reset discards the working layout, so offer to save it first like any other replace.
                SettingsLayoutProfilesUi.guardUnsaved(this, LayoutProfile("", "", SettingsLayout())) {
                    SettingsLayoutStore.reset()
                    currentSettingsFragment()?.rebuildPreferences()
                }
            }.show()
    }

    private var _isScrollIdle by mutableStateOf(true)

    fun getExpandedHeaderHeightPx(): Int {
        val isOneUi =
            af.shizuku.manager.ShizukuSettings
                .isOneUiThemeEnabled()
        val isOneHanded =
            af.shizuku.manager.ShizukuSettings
                .isOneHandedModeEnabled()
        val isExpanded =
            isOneUi ||
                isOneHanded ||
                af.shizuku.manager.ShizukuSettings
                    .isExpandedHeadersEnabled()
        val dp = if (isExpanded) expandedHeaderHeightDp(resources.configuration.screenHeightDp) else 64f
        return (dp * resources.displayMetrics.density).toInt()
    }

    fun onPreferenceListScrolled(
        rv: androidx.recyclerview.widget.RecyclerView,
        dy: Int,
    ) {
        val state = preferenceScrollState ?: return
        val limit = state.heightOffsetLimit
        val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val firstPos = lm?.findFirstVisibleItemPosition() ?: 0
        if (firstPos <= 0) {
            val firstChild = lm?.findViewByPosition(0)
            if (firstChild != null) {
                val scrolledPx = (rv.paddingTop - firstChild.top).coerceAtLeast(0)
                state.heightOffset = (-scrolledPx.toFloat()).coerceIn(limit, 0f)
            } else {
                state.heightOffset = 0f
            }
        } else {
            state.heightOffset = limit
        }
        state.contentOffset -= dy
        _isScrollIdle = false
    }

    fun onPreferenceListScrolled(
        dy: Int,
        canScrollUp: Boolean = true,
        scrollOffset: Int = 0,
    ) {
        val state = preferenceScrollState ?: return
        val limit = state.heightOffsetLimit
        if (!canScrollUp) {
            state.heightOffset = 0f
        } else {
            state.heightOffset = (state.heightOffset - dy).coerceIn(limit, 0f)
        }
        state.contentOffset -= dy
        _isScrollIdle = false
    }

    fun onPreferenceListScrollIdle() {
        _isScrollIdle = true
    }

    fun onThemeChanged() {
        val newOneUi =
            af.shizuku.manager.ShizukuSettings
                .isOneUiThemeEnabled()
        val newOneHanded =
            af.shizuku.manager.ShizukuSettings
                .isOneHandedModeEnabled()
        if (isOneUi != newOneUi || isOneHanded != newOneHanded) {
            isOneUi = newOneUi
            isOneHanded = newOneHanded
            themeVersion++
            (supportFragmentManager.findFragmentById(R.id.fragment_container) as? BaseSettingsFragment)?.updateHeaderPadding()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        af.shizuku.manager.ShizukuSettings
            .getPreferences()
            ?.unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LAYOUT_EDITING, layoutEditing)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Rotation or process death must not quietly end an edit session.
        layoutEditing = savedInstanceState?.getBoolean(STATE_LAYOUT_EDITING) == true &&
            af.shizuku.manager.ShizukuSettings
                .isSettingsLayoutEditorEnabled()
        // AppActivity.onCreate() already calls enableEdgeToEdge() (which sets
        // setDecorFitsSystemWindows=false) based on the user's setting and Android version.
        // Repeating it unconditionally here was inconsistent with HomeActivity and caused
        // mismatched window state during the Explode transition, crashing on Android 16 (#483).

        af.shizuku.manager.ShizukuSettings
            .getPreferences()
            ?.registerOnSharedPreferenceChangeListener(prefsListener)

        supportFragmentManager.addOnBackStackChangedListener {
            af.shizuku.manager.widget.FloatingNavBar
                .reveal(this)
            val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container) as? BaseSettingsFragment
            val title = currentFragment?.getTitle()?.toString()
            if (title != null) {
                currentTitle = title
            } else if (supportFragmentManager.backStackEntryCount == 0) {
                currentTitle = getString(R.string.settings_title)
            }
        }

        SettingsSearchEngine.init(this)

        currentTitle = getString(R.string.settings_title)

        setContent {
            val tv = themeVersion
            af.shizuku.core.ui.compose.AppTheme(
                isExpressiveMotion =
                    af.shizuku.manager.ShizukuSettings
                        .isExpressiveMotionScheme(),
                motionScheme =
                    af.shizuku.manager.utils.DesignMotion
                        .composeScheme(),
                isBlackNightTheme =
                    af.shizuku.manager.app.ThemeHelper
                        .isBlackNightTheme(this),
                isAmoledPlus =
                    af.shizuku.manager.ShizukuSettings
                        .isAmoledPlusEnabled(),
                isOneUi = isOneUi,
                isBoldTypography =
                    af.shizuku.manager.ShizukuSettings
                        .isBoldTypographyEnabled(),
                isHighContrast =
                    af.shizuku.manager.ShizukuSettings
                        .isHighContrastEnabled(),
                isRoundedEdges =
                    af.shizuku.manager.ShizukuSettings
                        .isRoundedEdgesEnabled(),
                themeVersion = tv,
            ) {
                val customName =
                    af.shizuku.manager.ShizukuSettings
                        .getCustomAppName(this)
                val displayTitle =
                    if (currentTitle == getString(R.string.settings_title) && customName != getString(R.string.app_name)) {
                        "$customName Settings"
                    } else {
                        currentTitle
                    }
                SettingsScreen(
                    title = displayTitle,
                    isOneUi = isOneUi,
                    isOneHanded = isOneHanded,
                    showNavigateUp =
                        !(
                            af.shizuku.manager.widget.FloatingNavBar
                                .isTopLevel(this@SettingsActivity) &&
                                supportFragmentManager.backStackEntryCount == 0
                        ),
                    onNavigateUp = {
                        if (!onSupportNavigateUp()) {
                            finish()
                        }
                    },
                    onNavigateToSetting = { item -> navigateToSetting(item) },
                    layoutMenuEnabled =
                        af.shizuku.manager.ShizukuSettings
                            .isSettingsLayoutEditorEnabled(),
                    layoutEditing = layoutEditing,
                    onToggleLayoutEdit = { toggleLayoutEditing() },
                    onResetLayout = { confirmResetLayout() },
                    onLayouts = {
                        SettingsLayoutProfilesUi.show(
                            this,
                            onExport = { exportLayout.launch("shizuku-settings-layout.json") },
                            onImport = { importLayout.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        ) { currentSettingsFragment()?.rebuildPreferences() }
                    },
                    searchResults = searchResults,
                    onSearchQueryChanged = { query ->
                        if (query.isBlank()) {
                            searchResults = emptyList()
                        } else {
                            searchResults = SettingsSearchEngine.search(this, query)
                        }
                    },
                    onContainerCreated = containerCreated@{
                        if (isFinishing || isDestroyed || supportFragmentManager.isDestroyed) return@containerCreated
                        val existing = supportFragmentManager.findFragmentById(R.id.fragment_container)
                        if (existing == null) {
                            val highlightKey = intent?.getStringExtra("highlight_key")
                            val initialFragmentName = intent?.getStringExtra(EXTRA_INITIAL_FRAGMENT)
                            val initialItem = highlightKey?.let { SettingsSearchEngine.findItemByKey(this@SettingsActivity, it) }
                            if (initialItem != null) {
                                intent?.removeExtra("highlight_key")
                                val backToCaller = intent?.getBooleanExtra(EXTRA_BACK_TO_CALLER, false) == true
                                val rootFrag = SettingsFragment()
                                val targetFrag =
                                    supportFragmentManager.fragmentFactory.instantiate(classLoader, initialItem.fragmentClass).apply {
                                        arguments =
                                            Bundle().apply {
                                                putString("highlight_key", initialItem.key)
                                                // The row may have been moved or hidden in the layout editor.
                                                putBoolean(SettingsLayoutStore.ARG_SHOW_ALL, true)
                                            }
                                    }
                                applySharedAxis(targetFrag)
                                runCatching {
                                    supportFragmentManager
                                        .beginTransaction()
                                        .replace(R.id.fragment_container, rootFrag)
                                        .commitNowAllowingStateLoss()
                                    supportFragmentManager
                                        .beginTransaction()
                                        .setReorderingAllowed(true)
                                        .replace(R.id.fragment_container, targetFrag)
                                        .apply { if (!backToCaller) addToBackStack(null) }
                                        .commitAllowingStateLoss()
                                }.onFailure {
                                    runCatching {
                                        supportFragmentManager
                                            .beginTransaction()
                                            .replace(R.id.fragment_container, SettingsFragment())
                                            .commitAllowingStateLoss()
                                    }
                                }
                            } else if (!initialFragmentName.isNullOrBlank()) {
                                val targetFrag =
                                    runCatching {
                                        supportFragmentManager.fragmentFactory.instantiate(classLoader, initialFragmentName)
                                    }.getOrNull() ?: SettingsFragment()
                                runCatching {
                                    supportFragmentManager
                                        .beginTransaction()
                                        .replace(R.id.fragment_container, targetFrag)
                                        .commitNowAllowingStateLoss()
                                }.onFailure {
                                    runCatching {
                                        supportFragmentManager
                                            .beginTransaction()
                                            .replace(R.id.fragment_container, targetFrag)
                                            .commitAllowingStateLoss()
                                    }
                                }
                            } else {
                                runCatching {
                                    supportFragmentManager
                                        .beginTransaction()
                                        .replace(R.id.fragment_container, SettingsFragment())
                                        .commitNowAllowingStateLoss()
                                }.onFailure {
                                    // commitNow throws while the FM is mid-transaction; a queued
                                    // commit still fills the container instead of leaving it blank.
                                    runCatching {
                                        supportFragmentManager
                                            .beginTransaction()
                                            .replace(R.id.fragment_container, SettingsFragment())
                                            .commitAllowingStateLoss()
                                    }
                                }
                            }
                        } else if (existing.view == null || existing.view?.parent == null) {
                            // After recreate the FragmentManager restores the fragment before this
                            // Compose-hosted container exists, so it builds the view with no parent:
                            // view != null yet nothing is attached. Detach/attach rebuilds it into
                            // the container (back stack and saved scroll state are untouched).
                            // Two transactions: in one, they cancel out and the page stays blank.
                            runCatching {
                                supportFragmentManager
                                    .beginTransaction()
                                    .detach(existing)
                                    .commitNowAllowingStateLoss()
                                supportFragmentManager
                                    .beginTransaction()
                                    .attach(existing)
                                    .commitNowAllowingStateLoss()
                                if (existing.view == null) {
                                    val fresh =
                                        supportFragmentManager.fragmentFactory.instantiate(classLoader, existing.javaClass.name)
                                    fresh.arguments = existing.arguments
                                    supportFragmentManager
                                        .beginTransaction()
                                        .replace(R.id.fragment_container, fresh)
                                        .commitNowAllowingStateLoss()
                                }
                            }.onFailure {
                                runCatching {
                                    supportFragmentManager
                                        .beginTransaction()
                                        .replace(R.id.fragment_container, SettingsFragment())
                                        .commitAllowingStateLoss()
                                }
                            }
                        }
                    },
                    isScrollIdle = _isScrollIdle,
                    onScrollStateCreated = { preferenceScrollState = it },
                )
            }
        }
    }

    // A tap can land after the screen is closing (SHIZUKUPLUS-A2: "FragmentManager has been
    // destroyed"); a commit then throws, so drop the navigation instead.
    private fun canNavigate() = !isFinishing && !isDestroyed && !supportFragmentManager.isDestroyed && !supportFragmentManager.isStateSaved

    fun navigateToSetting(
        item: SettingsSearchEngine.SettingItem,
        showAll: Boolean = false,
    ) {
        if (!canNavigate()) return
        val fragment = supportFragmentManager.fragmentFactory.instantiate(classLoader, item.fragmentClass)
        fragment.arguments =
            Bundle().apply {
                putString("highlight_key", item.key)
                // Opened from a layout shortcut: show the original row even though it was moved away.
                if (showAll) putBoolean(SettingsLayoutStore.ARG_SHOW_ALL, true)
            }

        applySharedAxis(fragment)
        supportFragmentManager
            .beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.fragment_container, fragment)
            .addToBackStack(null)
            .commit()
        // Title is updated by the fragment's onResume → updateTitle(); no need to set it here.
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat,
        pref: Preference,
    ): Boolean {
        val fragmentName = pref.fragment ?: return false
        if (!canNavigate()) return true
        val fragment = supportFragmentManager.fragmentFactory.instantiate(classLoader, fragmentName)
        fragment.arguments = pref.extras

        applySharedAxis(fragment)
        supportFragmentManager
            .beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.fragment_container, fragment)
            .addToBackStack(null)
            .commit()

        currentTitle = pref.title?.toString() ?: currentTitle
        return true
    }

    /**
     * M3 Shared Axis X screen transitions: settings pages slide on the shared X axis
     * (forward in, back out) instead of cutting.
     */
    private fun applySharedAxis(next: androidx.fragment.app.Fragment) {
        if (!af.shizuku.manager.ShizukuSettings
                .isExpressiveAnimationsEnabled() &&
            !af.shizuku.manager.ShizukuSettings
                .isExperimentalScreenTransitionsEnabled()
        ) {
            return
        }
        val axis = com.google.android.material.transition.MaterialSharedAxis.X
        next.enterTransition =
            com.google.android.material.transition
                .MaterialSharedAxis(axis, true)
        next.returnTransition =
            com.google.android.material.transition
                .MaterialSharedAxis(axis, false)
        supportFragmentManager.findFragmentById(R.id.fragment_container)?.apply {
            exitTransition =
                com.google.android.material.transition
                    .MaterialSharedAxis(axis, true)
            reenterTransition =
                com.google.android.material.transition
                    .MaterialSharedAxis(axis, false)
        }
    }

    fun updateTitle(title: String) {
        currentTitle = title
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            return true
        }
        return super.onSupportNavigateUp()
    }

    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(
                android.app.Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.activity_app_close_enter,
                R.anim.activity_app_close_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(
                R.anim.activity_app_close_enter,
                R.anim.activity_app_close_exit,
            )
        }
    }
}

/**
 * Expanded settings header height, shared by the Compose header and the preference list's top
 * padding so the two can never drift apart. One UI / one-handed keep a tall reach-friendly header;
 * plain "expanded headers" use the M3 large top app bar range instead of a third of the screen.
 */
internal fun expandedHeaderHeightDp(screenHeightDp: Int): Float {
    val reachMode =
        af.shizuku.manager.ShizukuSettings
            .isOneUiThemeEnabled() ||
            af.shizuku.manager.ShizukuSettings
                .isOneHandedModeEnabled()
    return if (reachMode) {
        (screenHeightDp * 0.30f).coerceIn(200f, 290f)
    } else {
        (screenHeightDp * 0.22f).coerceIn(152f, 200f)
    }
}
