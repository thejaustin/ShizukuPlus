package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ShizukuSettings.Keys.*
import af.shizuku.manager.adb.AdbStarter
import af.shizuku.manager.app.SnackbarHelper
import af.shizuku.manager.receiver.NotifCancelReceiver
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.IconMeaning
import af.shizuku.manager.utils.IconStyleHelper
import af.shizuku.manager.utils.ProfileCopies
import af.shizuku.manager.utils.SettingsHelper
import af.shizuku.manager.utils.ShizukuStateMachine
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Parcelable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import rikka.html.text.HtmlCompat
import rikka.recyclerview.fixEdgeEffect
import kotlin.coroutines.resume

abstract class BaseSettingsFragment : PreferenceFragmentCompat() {
    companion object {
        private const val KEY_RV_SCROLL_STATE = "rv_scroll_state"
        private const val ROW_TRIES = 10
        private const val ROW_RETRY_MS = 100L
    }

    protected lateinit var batteryOptimizationListener: ActivityResultLauncher<Intent>
    protected var batteryOptimizationContinuation: CancellableContinuation<Boolean>? = null
    private val activeDialogs = mutableListOf<android.app.Dialog>()

    // Drawables captured from preference XML before any icon styling is applied. Re-applying
    // from originals (not from already-styled drawables) avoids stacked tints when the user
    // changes icon style while staying on the settings page.
    private val originalIcons = HashMap<String, android.graphics.drawable.Drawable?>()

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceManager.setStorageDeviceProtected()
        preferenceManager.sharedPreferencesName = ShizukuSettings.NAME
        preferenceManager.sharedPreferencesMode = android.content.Context.MODE_PRIVATE

        batteryOptimizationListener =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                val accepted = SettingsHelper.isIgnoringBatteryOptimizations(requireContext())
                batteryOptimizationContinuation?.resume(accepted)
            }

        buildPreferences(savedInstanceState, rootKey)
    }

    // Original (pre-edit) titles of rows the layout editor can touch, for the editor's hint text.
    private var layoutOriginalTitles: Map<String, CharSequence?> = emptyMap()

    private fun buildPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        // Lets the list animate rows being dragged instead of redrawing everything.
        if (ShizukuSettings.isSettingsLayoutEditorEnabled()) {
            preferenceManager.preferenceComparisonCallback = PreferenceManager.SimplePreferenceComparisonCallback()
        }
        isBuilding = true
        try {
            onCreateSettingsPreferences(savedInstanceState, rootKey)
        } finally {
            isBuilding = false
        }
        finishScreen()
    }

    private var isBuilding = false

    /** Layout edits, icon styling and locks: everything a page's rows need after they were made. */
    private fun finishScreen() {
        preferenceScreen?.let {
            IconMeaning.learn(it)
            // Layout edits go in before icons are captured, so a re-icon is styled like any other.
            if (ShizukuSettings.isSettingsLayoutEditorEnabled()) {
                // A bad saved or imported layout must never keep the page from opening.
                layoutOriginalTitles =
                    try {
                        SettingsLayoutEditor.apply(
                            requireContext(),
                            javaClass.name,
                            it,
                            arguments?.getBoolean(SettingsLayoutStore.ARG_SHOW_ALL) == true,
                            editing = layoutEditing,
                        ) { item -> (activity as? SettingsActivity)?.navigateToSetting(item, showAll = true) }
                    } catch (e: RuntimeException) {
                        timber.log.Timber
                            .tag("BaseSettings")
                            .e(e, "Layout overlay failed; showing the default page")
                        emptyMap()
                    }
                if (layoutEditing) SettingsLayoutEditor.expandAll(it)
            }
            ExperimentalIcons.applyToTree(it)
            captureOriginalIcons(it)
            IconMeaning.learn(it) // Rows the layout brought in from other pages.
            IconStyleHelper.applyToTree(requireContext(), it)
            fixDeprecatedListPreferenceSummaries(it)
            if (ShizukuSettings.isSettingDisablingOptional()) {
                bypassSettingDisabling(it)
            }
            lockServerSettingsInCopy()
        }
    }

    /**
     * In a copy of the app in another profile, service settings belong to the main copy: show what
     * the server really has and don't let the rows be changed (#777). Runs again on resume, after
     * pages have re-enabled rows of their own.
     */
    private fun lockServerSettingsInCopy() {
        if (!ProfileCopies.isThisACopy) return
        val switches = mutableMapOf<androidx.preference.TwoStatePreference, String>()
        for ((key, serverName) in ProfileCopies.SERVER_SETTINGS) {
            val pref = findPreference<Preference>(key) ?: continue
            pref.isPersistent = false
            pref.dependency = null
            pref.isEnabled = false
            if (pref !is androidx.preference.PreferenceGroup) {
                pref.summaryProvider = null
                pref.setCustomSummary(getString(R.string.profile_copy_setting_locked))
            }
            if (serverName != null && pref is androidx.preference.TwoStatePreference) switches[pref] = serverName
        }
        if (switches.isEmpty()) return
        lifecycleScope.launch {
            val values =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val service =
                            moe.shizuku.server.IShizukuService.Stub
                                .asInterface(rikka.shizuku.Shizuku.getBinder())
                        switches.mapValues { service.isPlusFeatureEnabled(it.value) }
                    }.getOrNull()
                } ?: return@launch
            values.forEach { (pref, on) -> pref.isChecked = on }
        }
    }

    /** True while the user is editing the settings layout in place. */
    var layoutEditing: Boolean = false
        private set

    fun setLayoutEditing(editing: Boolean) {
        if (layoutEditing == editing) return
        layoutEditing = editing
        if (SettingsLayoutStore.load().hidden.isNotEmpty()) {
            rebuildPreferences()
        } else if (editing) {
            preferenceScreen?.let { SettingsLayoutEditor.expandAll(it) }
        }
        applyEditBackdrop(animate = true)
    }

    private var pageBgColor: Int = 0
    private var backdropAnimator: android.animation.ValueAnimator? = null

    /** Tints the page background toward the primary colour while editing so edit mode is obvious. */
    private fun applyEditBackdrop(animate: Boolean) {
        val rv = listView ?: return
        val ctx = rv.context
        val base = pageBgColor
        if (base == 0) return
        val primary =
            com.google.android.material.color.MaterialColors
                .getColor(ctx, androidx.appcompat.R.attr.colorPrimary, base)
        val target =
            if (layoutEditing) {
                androidx.core.graphics.ColorUtils
                    .blendARGB(base, primary, 0.10f)
            } else {
                base
            }
        val from = (rv.background as? android.graphics.drawable.ColorDrawable)?.color ?: base
        val animations =
            android.provider.Settings.Global
                .getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        if (!animate || !animations) {
            rv.setBackgroundColor(target)
            return
        }
        backdropAnimator?.cancel()
        backdropAnimator =
            android.animation.ValueAnimator.ofArgb(from, target).apply {
                duration = 250
                addUpdateListener { rv.setBackgroundColor(it.animatedValue as Int) }
                start()
            }
    }

    /** Rebuilds this page from its XML plus the saved layout, keeping the scroll position. */
    fun rebuildPreferences() =
        keepingScroll {
            originalIcons.clear()
            buildPreferences(null, arguments?.getString(ARG_PREFERENCE_ROOT))
        }

    /**
     * Runs [rebuild] (which may clear and re-add every preference) and puts the list back where
     * it was, so changing a setting never throws the page back to the top.
     */
    protected fun keepingScrollPosition(rebuild: () -> Unit) =
        keepingScroll {
            rebuild()
            // Rows made again have plain icons. The first build is finished by buildPreferences.
            if (!isBuilding) {
                originalIcons.clear()
                finishScreen()
            }
        }

    private fun keepingScroll(rebuild: () -> Unit) {
        val rv = listView
        val state = rv?.layoutManager?.onSaveInstanceState()
        rebuild()
        rv?.post { state?.let { rv.layoutManager?.onRestoreInstanceState(it) } }
    }

    private fun getPrefIconCacheKey(
        pref: androidx.preference.Preference,
        index: Int,
    ): String = pref.key ?: "pref_${index}_${pref.title?.toString().hashCode()}"

    private fun captureOriginalIcons(group: androidx.preference.PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is androidx.preference.PreferenceGroup) {
                captureOriginalIcons(pref)
                if (pref is androidx.preference.PreferenceCategory) continue
            }
            pref.icon?.let { icon ->
                val key = getPrefIconCacheKey(pref, i)
                originalIcons[key] = icon.constantState?.newDrawable() ?: icon
            }
        }
    }

    /**
     * Re-applies the current icon style to all preferences from their original (unstyled)
     * drawables. Safe to call any number of times — always starts from the original, so
     * repeated calls don't stack tints or wrap LayerDrawables in more LayerDrawables.
     */
    fun refreshIconStyles() {
        val screen = preferenceScreen ?: return
        val ctx = context ?: return
        val rv = listView
        val layoutManager = rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val firstPos = layoutManager?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
        val firstView = if (firstPos != RecyclerView.NO_POSITION) layoutManager?.findViewByPosition(firstPos) else null
        val offsetTop = (firstView?.top ?: (rv?.paddingTop ?: 0)) - (rv?.paddingTop ?: 0)

        val style = IconStyleHelper.current()
        val colorMode = IconStyleHelper.currentColorMode()
        IconMeaning.learn(screen)
        reapplyIconStyles(ctx, screen, style, colorMode)

        if (firstPos != RecyclerView.NO_POSITION && layoutManager != null) {
            layoutManager.scrollToPositionWithOffset(firstPos, offsetTop)
            rv?.post {
                layoutManager.scrollToPositionWithOffset(firstPos, offsetTop)
            }
        }
    }

    private fun reapplyIconStyles(
        ctx: Context,
        group: androidx.preference.PreferenceGroup,
        style: IconStyleHelper.Style,
        colorMode: IconStyleHelper.ColorMode,
    ) {
        var count = 0
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is androidx.preference.PreferenceGroup) {
                reapplyIconStyles(ctx, pref, style, colorMode)
                if (pref is androidx.preference.PreferenceCategory) continue
            }
            val key = getPrefIconCacheKey(pref, i)
            val original =
                originalIcons[key] ?: pref.icon?.let {
                    val copy = it.constantState?.newDrawable(ctx.resources) ?: it
                    originalIcons[key] = copy
                    copy
                } ?: continue
            // A fresh copy each time: mutate() on the cached original returns that same object, so
            // tinting it also changed the copy the previous styled icon still held.
            val fresh = original.constantState?.newDrawable(ctx.resources)?.mutate() ?: original.mutate()
            pref.icon = IconStyleHelper.stylize(ctx, fresh, style, colorMode, pref.key)
            count++
        }
        timber.log.Timber.tag("BaseSettings").d(
            "reapplyIconStyles: updated %d icons in group '%s' (style=%s, mode=%s)",
            count,
            group.key ?: group.title ?: "root",
            style,
            colorMode,
        )
    }

    /**
     * `android:summary="%s"` on a ListPreference (used throughout the settings XML to show the
     * selected entry's label as the summary) logs "Setting a summary with a String formatting
     * marker is no longer supported" on every bind - AndroidX deprecated the format-string
     * summary in favor of ListPreference.SimpleSummaryProvider, which renders identically.
     * Walking the tree here fixes every occurrence at once instead of touching each preference's
     * binding code individually.
     */
    private fun fixDeprecatedListPreferenceSummaries(group: androidx.preference.PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            when (val pref = group.getPreference(i)) {
                is androidx.preference.ListPreference -> {
                    // Guard: some rikka SimpleMenuPreference instances with useSimpleSummaryProvider
                    // already have SimpleSummaryProvider installed by the time we reach here. Their
                    // getSummary() can return "%s" in edge cases (e.g. value doesn't match any entry),
                    // which would trick this check into calling setSummaryProvider() a second time —
                    // throwing "Preference already has a SummaryProvider set." (#529 crash).
                    if (pref.summary == "%s" && pref.summaryProvider == null) {
                        pref.summaryProvider =
                            androidx.preference.ListPreference.SimpleSummaryProvider
                                .getInstance()
                    }
                }
                is androidx.preference.PreferenceGroup -> fixDeprecatedListPreferenceSummaries(pref)
            }
        }
    }

    protected fun bypassSettingDisabling(group: androidx.preference.PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is androidx.preference.PreferenceGroup) {
                bypassSettingDisabling(pref)
            }
            pref.dependency = null
            pref.isEnabled = true
        }
    }

    abstract fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    )

    override fun onPreferenceTreeClick(preference: androidx.preference.Preference): Boolean {
        // Switches play their own toggle-on/off haptic (GrayableIconSwitchPreference); a generic
        // tap on top made every toggle a muddy double buzz.
        if (preference !is androidx.preference.TwoStatePreference) HapticUtils.tap(requireView())
        return super.onPreferenceTreeClick(preference)
    }

    open fun getTitle(): CharSequence? = null

    override fun onResume() {
        (activity as? SettingsActivity)?.let { setLayoutEditing(it.layoutEditing) }
        super.onResume()

        val title = getTitle()
        if (title != null) {
            (activity as? SettingsActivity)?.updateTitle(title.toString())
        }
        updateHeaderPadding()

        if (ShizukuSettings.isSettingDisablingOptional()) {
            view?.post {
                preferenceScreen?.let { bypassSettingDisabling(it) }
                lockServerSettingsInCopy()
            }
        }
        if (ProfileCopies.isThisACopy) view?.post { if (isAdded) lockServerSettingsInCopy() }

        val highlightKey = arguments?.getString("highlight_key")
        if (!highlightKey.isNullOrEmpty()) {
            listView?.post {
                // Auto-expand the parent CollapsiblePreferenceCategory if it's collapsed so the
                // target preference is actually visible in the adapter before we try to scroll.
                val targetPref = findPreference<androidx.preference.Preference>(highlightKey)
                (targetPref?.parent as? CollapsiblePreferenceCategory)?.expand()
                // A link to a whole group (category_app_interactions etc.) opens that group too.
                (targetPref as? CollapsiblePreferenceCategory)?.expand()

                if (targetPref != null && isHiddenByPage(targetPref)) {
                    explainHiddenRow(targetPref)
                } else {
                    listView?.let { scrollToRow(it, highlightKey) }
                }
            }
            arguments?.remove("highlight_key")
        }
    }

    /** Hidden by the page itself. A row hidden in the layout editor was the user's choice. */
    private fun isHiddenByPage(row: Preference) =
        !row.isVisible && !(ShizukuSettings.isSettingsLayoutEditorEnabled() && row.key in SettingsLayoutStore.load().hidden)

    /** Goes to the setting that brings [row] back and says so, or says it isn't available. */
    private fun explainHiddenRow(row: Preference) {
        val host = activity as? SettingsActivity ?: return
        val key =
            HiddenRows.shownBy(row.key) { other ->
                val pref = findPreference<Preference>(other)
                (pref?.parent as? CollapsiblePreferenceCategory)?.expand()
                pref?.isVisible == false
            }
        val here = key?.let { findPreference<Preference>(it) }
        val elsewhere = if (here == null) key?.let { SettingsSearchEngine.findItemByKey(host, it) } else null
        if (here != null) {
            listView?.let { scrollToRow(it, here.key) }
        } else if (elsewhere != null) {
            host.navigateToSetting(elsewhere)
        }
        val shownBy = here?.title ?: elsewhere?.title
        SnackbarHelper.show(
            host,
            host.findViewById(android.R.id.content),
            if (shownBy != null) {
                getString(R.string.settings_hidden_row_hint, row.title, shownBy)
            } else {
                getString(R.string.settings_hidden_row_unavailable, row.title)
            },
            duration = com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
        )
    }

    /** Opening a folded group fills the list a moment later, so a row that isn't there yet is looked for again. */
    private fun scrollToRow(
        list: RecyclerView,
        key: String,
        triesLeft: Int = ROW_TRIES,
    ) {
        // The page was rebuilt meanwhile (rotation): the new list has its own scroll position.
        if (view == null || listView !== list) return
        // Not list.adapter: that is the wrapper from onCreateAdapter, which has no getItem().
        val adapter = preferenceAdapter as? androidx.preference.PreferenceGroupAdapter
        val position = adapter?.let { a -> (0 until a.itemCount).firstOrNull { a.getItem(it)?.key == key } }
        if (position == null) {
            if (triesLeft > 0) list.postDelayed({ scrollToRow(list, key, triesLeft - 1) }, ROW_RETRY_MS)
            return
        }
        list.smoothScrollToPosition(position)
        list.postDelayed({ highlightRow(list, position) }, 400)
    }

    /** Waits for a long scroll to reach the row, then washes it with colour once. */
    private fun highlightRow(
        list: RecyclerView,
        position: Int,
        triesLeft: Int = ROW_TRIES,
    ) {
        if (view == null || listView !== list) return
        val itemView = list.findViewHolderForAdapterPosition(position)?.itemView
        if (itemView == null) {
            if (triesLeft > 0) list.postDelayed({ highlightRow(list, position, triesLeft - 1) }, ROW_RETRY_MS)
            return
        }
        val defaultBg = itemView.background
        // A wash of the primary colour rather than its container: the row's
        // text keeps its own colour, and a container can be light in a dark
        // theme (high-contrast schemes), which left white text on it (#687).
        val tint =
            com.google.android.material.color.MaterialColors
                .getColor(itemView, androidx.appcompat.R.attr.colorPrimary)
        val highlight =
            android.graphics.drawable.ColorDrawable(
                androidx.core.graphics.ColorUtils
                    .setAlphaComponent(tint, 0x3D),
            )
        itemView.background = highlight
        android.animation.ValueAnimator.ofInt(255, 0).apply {
            duration = ShizukuSettings.scaledAnimationDuration(700)
            startDelay = ShizukuSettings.scaledAnimationDuration(350)
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { highlight.alpha = it.animatedValue as Int }
            addListener(
                object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        itemView.background = defaultBg
                    }
                },
            )
            start()
        }
    }

    override fun onDestroyView() {
        backdropAnimator?.cancel()
        backdropAnimator = null
        activeDialogs.forEach { if (it.isShowing) it.dismiss() }
        activeDialogs.clear()
        listView?.let { rv ->
            rv.adapter = null
            for (i in rv.itemDecorationCount - 1 downTo 0) {
                rv.removeItemDecorationAt(i)
            }
        }
        super.onDestroyView()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        listView?.layoutManager?.onSaveInstanceState()?.let {
            outState.putParcelable(KEY_RV_SCROLL_STATE, it)
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        val savedScroll = savedInstanceState?.getParcelable<Parcelable>(KEY_RV_SCROLL_STATE) ?: return
        listView?.layoutManager?.onRestoreInstanceState(savedScroll)
        // Also post to ensure that once adapter population and header padding completes,
        // the list doesn't get pushed back to position 0.
        listView?.post {
            listView?.layoutManager?.onRestoreInstanceState(savedScroll)
        }
    }

    /**
     * Confirms an action with an M3 snackbar on this page; falls back to a toast if the page is
     * gone by the time an async result arrives (or isn't showing).
     */
    protected fun notifyUser(
        message: CharSequence?,
        long: Boolean = false,
    ) {
        if (message.isNullOrEmpty()) return
        val v = view
        if (v != null && isAdded && v.isAttachedToWindow) {
            af.shizuku.manager.app.SnackbarHelper.show(
                v.context,
                v,
                message.toString(),
                if (long) com.google.android.material.snackbar.Snackbar.LENGTH_LONG else com.google.android.material.snackbar.Snackbar.LENGTH_SHORT,
            )
        } else {
            val ctx = context ?: return
            android.widget.Toast
                .makeText(ctx, message, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT)
                .show()
        }
    }

    protected fun notifyUser(
        @androidx.annotation.StringRes message: Int,
        long: Boolean = false,
    ) = notifyUser(context?.getString(message), long)

    /**
     * Helper to show a dialog and track it for proper dismissal.
     */
    protected fun showDialog(builder: MaterialAlertDialogBuilder) {
        val dialog = builder.show()
        activeDialogs.add(dialog)
        dialog.setOnDismissListener { activeDialogs.remove(dialog) }
    }

    override fun onCreateRecyclerView(
        inflater: LayoutInflater,
        parent: ViewGroup,
        savedInstanceState: Bundle?,
    ): RecyclerView {
        val recyclerView = super.onCreateRecyclerView(inflater, parent, savedInstanceState)
        val context = recyclerView.context
        val cardMarginPx = context.resources.getDimensionPixelSize(R.dimen.margin_horizontal)

        // Fix: Disable LayoutTransition to prevent IllegalArgumentException
        // "Providing a LayoutTransition into RecyclerView is not supported"
        recyclerView.layoutTransition = null
        recyclerView.itemAnimator =
            androidx.recyclerview.widget.DefaultItemAnimator().apply {
                supportsChangeAnimations = false
            }

        val headerTopPx = (activity as? SettingsActivity)?.getExpandedHeaderHeightPx() ?: 0
        val isOled =
            (
                af.shizuku.manager.app.ThemeHelper
                    .isBlackNightTheme(context) ||
                    af.shizuku.manager.ShizukuSettings
                        .isAmoledPlusEnabled()
            ) &&
                rikka.core.util.ResourceUtils
                    .isNightMode(context.resources.configuration)
        val pageBgColor =
            if (isOled) {
                android.graphics.Color.BLACK
            } else {
                val pageBgValue = TypedValue()
                context.theme.resolveAttribute(R.attr.colorSurfaceContainerLow, pageBgValue, true)
                pageBgValue.data
            }
        this.pageBgColor = pageBgColor
        recyclerView.setBackgroundColor(pageBgColor)
        recyclerView.post { applyEditBackdrop(animate = false) }
        timber.log.Timber.tag("BaseSettings").d(
            "onCreateRecyclerView: isOled=%s, pageBgColor=0x%08X",
            isOled,
            pageBgColor,
        )
        recyclerView.setPadding(cardMarginPx, headerTopPx, cardMarginPx, 0)
        recyclerView.clipToPadding = false
        recyclerView.addItemDecoration(SettingsItemDecoration(context))

        ViewCompat.setOnApplyWindowInsetsListener(recyclerView) { _, insets ->
            val systemBarsInsets = insets.getInsets(Type.systemBars() or Type.displayCutout())
            val navBarClearancePx =
                if (ShizukuSettings.isFloatingNavBarEnabled()) {
                    af.shizuku.manager.widget.FloatingNavBar
                        .contentClearancePx(context)
                } else {
                    (20 * context.resources.displayMetrics.density).toInt()
                }
            val currentHeaderTop = (activity as? SettingsActivity)?.getExpandedHeaderHeightPx() ?: 0
            recyclerView.setPadding(
                cardMarginPx + systemBarsInsets.left,
                currentHeaderTop + systemBarsInsets.top,
                cardMarginPx + systemBarsInsets.right,
                systemBarsInsets.bottom + navBarClearancePx,
            )
            insets
        }

        recyclerView.fixEdgeEffect()
        if (ShizukuSettings.isSettingsLayoutEditorEnabled()) {
            SettingsLayoutEditor.attach(
                recyclerView,
                { layoutEditing },
                { pos -> (preferenceAdapter as? androidx.preference.PreferenceGroupAdapter)?.getItem(pos) },
                { rebuildPreferences() },
            ) { pref ->
                preferenceScreen?.let { screen ->
                    SettingsLayoutEditor.showEditSheet(
                        requireContext(),
                        javaClass.name,
                        screen,
                        pref,
                        layoutOriginalTitles[pref.key],
                    ) { rebuildPreferences() }
                }
            }
        }
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(
                    rv: RecyclerView,
                    dx: Int,
                    dy: Int,
                ) {
                    (activity as? SettingsActivity)?.onPreferenceListScrolled(rv, dy)
                }

                override fun onScrollStateChanged(
                    rv: RecyclerView,
                    newState: Int,
                ) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        (activity as? SettingsActivity)?.onPreferenceListScrollIdle()
                    }
                }
            },
        )
        return recyclerView
    }

    fun updateHeaderPadding() {
        val rv = listView ?: return
        val cardMarginPx = context?.resources?.getDimensionPixelSize(R.dimen.margin_horizontal) ?: return
        val currentHeaderTop = (activity as? SettingsActivity)?.getExpandedHeaderHeightPx() ?: 0
        val rootWindowInsets = ViewCompat.getRootWindowInsets(rv)
        val systemBarsInsets = rootWindowInsets?.getInsets(Type.systemBars() or Type.displayCutout())
        val navBarClearancePx =
            if (ShizukuSettings.isFloatingNavBarEnabled()) {
                af.shizuku.manager.widget.FloatingNavBar
                    .contentClearancePx(requireContext())
            } else {
                (20 * resources.displayMetrics.density).toInt()
            }
        val topInsets = systemBarsInsets?.top ?: 0
        val leftInsets = systemBarsInsets?.left ?: 0
        val rightInsets = systemBarsInsets?.right ?: 0
        val bottomInsets = systemBarsInsets?.bottom ?: 0
        val targetLeft = cardMarginPx + leftInsets
        val targetTop = currentHeaderTop + topInsets
        val targetRight = cardMarginPx + rightInsets
        val targetBottom = bottomInsets + navBarClearancePx
        if (rv.paddingLeft != targetLeft ||
            rv.paddingTop != targetTop ||
            rv.paddingRight != targetRight ||
            rv.paddingBottom != targetBottom
        ) {
            val layoutManager = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
            val firstPos = layoutManager?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
            val firstView = if (firstPos != RecyclerView.NO_POSITION) layoutManager?.findViewByPosition(firstPos) else null
            val offsetTop = (firstView?.top ?: rv.paddingTop) - rv.paddingTop

            rv.setPadding(targetLeft, targetTop, targetRight, targetBottom)

            if (firstPos != RecyclerView.NO_POSITION && layoutManager != null) {
                layoutManager.scrollToPositionWithOffset(firstPos, offsetTop)
            }
        }
        ViewCompat.requestApplyInsets(rv)
    }

    private var preferenceAdapter: RecyclerView.Adapter<*>? = null

    override fun onCreateAdapter(preferenceScreen: androidx.preference.PreferenceScreen): RecyclerView.Adapter<*> {
        val adapter = super.onCreateAdapter(preferenceScreen)
        preferenceAdapter = adapter
        return object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            init {
                setHasStableIds(adapter.hasStableIds())
                stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
                adapter.registerAdapterDataObserver(
                    object : RecyclerView.AdapterDataObserver() {
                        override fun onChanged() = notifyDataSetChanged()

                        override fun onItemRangeChanged(
                            positionStart: Int,
                            itemCount: Int,
                        ) = notifyItemRangeChanged(positionStart, itemCount)

                        override fun onItemRangeChanged(
                            positionStart: Int,
                            itemCount: Int,
                            payload: Any?,
                        ) = notifyItemRangeChanged(positionStart, itemCount, payload)

                        override fun onItemRangeInserted(
                            positionStart: Int,
                            itemCount: Int,
                        ) = notifyItemRangeInserted(positionStart, itemCount)

                        override fun onItemRangeRemoved(
                            positionStart: Int,
                            itemCount: Int,
                        ) = notifyItemRangeRemoved(positionStart, itemCount)

                        override fun onItemRangeMoved(
                            fromPosition: Int,
                            toPosition: Int,
                            itemCount: Int,
                        ) {
                            for (i in 0 until itemCount) notifyItemMoved(fromPosition + i, toPosition + i)
                        }
                    },
                )
            }

            private val rowTitleColors by lazy {
                if (af.shizuku.manager.ShizukuSettings
                        .isTintedSettingTitlesEnabled()
                ) {
                    tintedTitleColors(requireContext())
                } else {
                    null
                }
            }

            override fun getItemCount(): Int = adapter.itemCount

            override fun getItemViewType(position: Int): Int = adapter.getItemViewType(position)

            override fun getItemId(position: Int): Long = adapter.getItemId(position)

            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int,
            ): RecyclerView.ViewHolder = adapter.onCreateViewHolder(parent, viewType)

            override fun onBindViewHolder(
                holder: RecyclerView.ViewHolder,
                position: Int,
            ) {
                adapter.onBindViewHolder(holder, position)
                // Ensure no preference titles or summaries cut off with ellipses or truncate
                holder.itemView.findViewById<android.widget.TextView>(android.R.id.title)?.let { tv ->
                    tv.isSingleLine = false
                    tv.maxLines = 4
                    tv.ellipsize = null
                }
                holder.itemView.findViewById<android.widget.TextView>(android.R.id.summary)?.let { tv ->
                    tv.isSingleLine = false
                    tv.maxLines = 10
                    tv.ellipsize = null
                }
                val pref = (adapter as? androidx.preference.PreferenceGroupAdapter)?.getItem(position)
                // Tinted names (experimental): headings keep the full accent, and rows that can't be
                // tapped keep their summary colour.
                if (rowTitleColors != null && pref != null && pref.isSelectable && pref !is androidx.preference.PreferenceGroup && pref !is StatusBannerPreference) {
                    holder.itemView.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(rowTitleColors)
                }
                if (pref != null && pref !is PlusFeaturePreference) {
                    // No tooltip: the row's title and summary are already visible (M3 keeps
                    // tooltips for unlabelled controls) and TalkBack read them twice.
                    val hasHelp =
                        af.shizuku.manager.knowledgebase.KnowledgebaseRegistry
                            .topicForPrefKey(pref.key) != null
                    // Long-press opens help: name the action so TalkBack announces it.
                    androidx.core.view.ViewCompat.replaceAccessibilityAction(
                        holder.itemView,
                        androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                        if (hasHelp) holder.itemView.context.getString(R.string.settings_help) else null,
                        null,
                    )
                    holder.itemView.setOnLongClickListener {
                        if (layoutEditing) return@setOnLongClickListener false
                        val topicId =
                            af.shizuku.manager.knowledgebase.KnowledgebaseRegistry
                                .topicForPrefKey(pref.key)
                        if (topicId != null) {
                            HapticUtils.tap(holder.itemView)
                            af.shizuku.manager.knowledgebase.KnowledgebaseHelper
                                .show(holder.itemView.context, topicId)
                            true
                        } else {
                            false
                        }
                    }
                }
            }
        }
    }

    /** The normal text colour with some of the accent in it. Both read well on a card, so the mix does too. */
    private fun tintedTitleColors(context: android.content.Context): android.content.res.ColorStateList {
        val text =
            com.google.android.material.color.MaterialColors
                .getColor(context, com.google.android.material.R.attr.colorOnSurface, 0)
        val accent =
            com.google.android.material.color.MaterialColors
                .getColor(context, androidx.appcompat.R.attr.colorPrimary, text)
        val tinted =
            androidx.core.graphics.ColorUtils
                .blendARGB(text, accent, 0.4f)
        val disabled =
            androidx.core.graphics.ColorUtils
                .setAlphaComponent(text, 0x61)
        return android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(disabled, tinted),
        )
    }

    protected fun needsRestart(
        setting: String,
        newValue: Any? = null,
    ): Boolean {
        val currentPort = EnvironmentUtils.getAdbTcpPort()
        return when (setting) {
            KEY_TCP_MODE -> {
                val newMode = newValue as? Boolean ?: ShizukuSettings.getTcpMode()
                (currentPort > 0) != newMode
            }
            KEY_TCP_PORT -> {
                val newPort = newValue as? Int ?: ShizukuSettings.getTcpPort()
                (currentPort > 0) && (currentPort != newPort)
            }
            KEY_DHIZUKU_MODE -> true
            else -> false
        }
    }

    protected fun maybeGetRestartIcon(
        setting: String,
        @androidx.annotation.DrawableRes fallback: Int = 0,
    ): Drawable? {
        if (!needsRestart(setting)) {
            // Never return null for a setting with a static icon: assigning null wipes it.
            return if (fallback != 0) {
                tint(
                    androidx.core.content.ContextCompat
                        .getDrawable(requireContext(), fallback),
                )
            } else {
                null
            }
        }
        return tint(
            androidx.core.content.ContextCompat
                .getDrawable(requireContext(), R.drawable.ic_server_restart),
        )
    }

    protected fun tint(icon: Drawable?): Drawable? {
        val tintColor = TypedValue()
        requireContext().theme.resolveAttribute(R.attr.colorOnSurfaceVariant, tintColor, true)
        icon?.mutate()?.setTint(tintColor.data)
        return icon
    }

    /**
     * Confirms closing the live ADB TCP port, then closes it. [onClosing] fires while the port is
     * being closed (so the UI can show progress), [onFinished] always fires afterwards, and
     * [applyChange] only runs when the port actually closed.
     */
    protected fun promptStopTcp(
        onClosing: () -> Unit,
        onFinished: () -> Unit,
        applyChange: () -> Unit,
    ) {
        val context = requireContext()
        showDialog(
            MaterialAlertDialogBuilder(context)
                .setTitle(android.R.string.dialog_alert_title)
                .setMessage(context.getString(R.string.settings_tcp_mode_dialog_close_port))
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    lifecycleScope.launch {
                        onClosing()
                        try {
                            AdbStarter.stopTcp(context, EnvironmentUtils.getAdbTcpPort())
                        } finally {
                            applyChange()
                            onFinished()
                        }
                    }
                }.setNegativeButton(android.R.string.cancel, null),
        )
    }

    protected fun maybePromptRestart(
        setting: String,
        newValue: Any? = null,
        onCancel: (() -> Unit)? = null,
        applyChange: () -> Unit,
    ) {
        val context = requireContext()
        if (!ShizukuStateMachine.isRunning() || !needsRestart(setting, newValue)) {
            applyChange()
            context.sendBroadcast(Intent(context, NotifCancelReceiver::class.java))
        } else {
            val message =
                buildString {
                    append(context.getString(R.string.settings_restart_dialog_message))
                    if (setting == KEY_TCP_MODE) {
                        append(context.getString(R.string.settings_restart_dialog_message_wifi_required))
                    }
                }
            showDialog(
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.settings_restart_dialog_title)
                    .setMessage(HtmlCompat.fromHtml(message))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        applyChange()
                        ShizukuReceiverStarter.start(context, true)
                    }.setNegativeButton(android.R.string.cancel) { _, _ ->
                        onCancel?.invoke()
                    }.setOnCancelListener {
                        onCancel?.invoke()
                    },
            )
        }
    }

    protected fun maybeToggleBatterySensitiveSetting(
        newValue: Boolean,
        onResult: (Boolean) -> Unit,
    ) {
        val context = requireContext()
        if (!newValue || SettingsHelper.isIgnoringBatteryOptimizations(context) || EnvironmentUtils.isTelevision()) {
            onResult(true)
            return
        }
        lifecycleScope.launch {
            val result =
                suspendCancellableCoroutine<Boolean> { continuation ->
                    batteryOptimizationContinuation = continuation
                    SnackbarHelper.show(
                        context,
                        requireView(),
                        msg = context.getString(R.string.snackbar_battery_optimization_settings),
                        duration = 6000,
                        actionText = context.getString(R.string.snackbar_action_fix),
                        action = { SettingsHelper.requestIgnoreBatteryOptimizations(context, batteryOptimizationListener) },
                        onDismiss = { event ->
                            if (event != Snackbar.Callback.DISMISS_EVENT_ACTION && continuation.isActive) {
                                continuation.resume(false)
                            }
                        },
                    )
                }
            onResult(result)
        }
    }

    protected fun maybeToggleSecureSetting(
        newValue: Boolean,
        onResult: (Boolean) -> Unit,
    ) {
        val context = requireContext()
        if (!newValue || SettingsHelper.hasWriteSecureSettings(context) || EnvironmentUtils.isRooted()) {
            onResult(true)
            return
        }
        SettingsHelper.promptWriteSecureSettings(context)
        onResult(false)
    }

    /**
     * M3E segmented list: every row is its own segment separated by a small gap instead of one
     * big card with hairline dividers. Outer corners of a category use the ExtraLarge token,
     * inner corners are tight, and a pressed row morphs toward a rounder shape. Each row's outline
     * is clipped to its current shape so the ripple follows the morph.
     */
    protected class SettingsItemDecoration(
        context: Context,
    ) : af.shizuku.manager.widget.M3ECardItemDecoration(context) {
        private val effectiveCornerRadius: Float =
            if (!ShizukuSettings.isRoundedEdgesEnabled()) {
                0f
            } else {
                val cornerStyle = ShizukuSettings.getPreferences()?.getString("settings_card_corner_style", "global") ?: "global"
                when (cornerStyle) {
                    "sharp" -> 0f
                    "rounded" -> 12f * density
                    "large" -> 24f * density
                    "squircle" -> 28f * density
                    "xlarge" -> 36f * density
                    else -> cornerRadius
                }
            }
        private val gap = context.resources.getDimension(R.dimen.settings_row_gap)
        private val innerRadius = if (!ShizukuSettings.isRoundedEdgesEnabled()) 0f else minOf(context.resources.getDimension(R.dimen.settings_inner_radius), effectiveCornerRadius)
        private val pressedRadius = if (!ShizukuSettings.isRoundedEdgesEnabled()) 0f else maxOf(context.resources.getDimension(R.dimen.settings_pressed_radius), effectiveCornerRadius)

        // Status banner (pos 0) gets a tinted card so it reads as "status" not "navigation".
        private val statusPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                val tv = android.util.TypedValue()
                context.theme.resolveAttribute(R.attr.colorSecondaryContainer, tv, true)
                it.color = tv.data
            }
        private val progress = java.util.WeakHashMap<View, Float>()
        private val shapes = java.util.WeakHashMap<View, FloatArray>()
        private val path = android.graphics.Path()
        private val rect = android.graphics.RectF()

        private val outlineProvider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(
                    view: View,
                    outline: android.graphics.Outline,
                ) {
                    val r = shapes[view]
                    if (r == null) {
                        outline.setRect(0, 0, view.width, view.height)
                        return
                    }
                    val p = android.graphics.Path()
                    p.addRoundRect(
                        android.graphics.RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()),
                        floatArrayOf(r[0], r[0], r[1], r[1], r[2], r[2], r[3], r[3]),
                        android.graphics.Path.Direction.CW,
                    )
                    @Suppress("DEPRECATION")
                    outline.setConvexPath(p)
                }
            }

        override fun getItemOffsets(
            outRect: android.graphics.Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return

            if (pos == 0) {
                outRect.top = 0
            } else if (followsSectionLabel(parent, pos)) {
                // Keep a section's cards tight under its label.
                outRect.top = (4 * density).toInt()
            } else if (isHeader(view) || !shouldDecorate(view) || startsGroup(parent, pos)) {
                outRect.top = context.resources.getDimensionPixelSize(R.dimen.settings_section_top_offset)
            } else {
                outRect.top = gap.toInt()
            }
        }

        override fun onDraw(
            c: android.graphics.Canvas,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val adapter = parent.adapter ?: return
            var animating = false
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i) ?: continue
                if (child.visibility != View.VISIBLE || !shouldDecorate(child)) continue
                val pos = parent.getChildAdapterPosition(child)
                if (pos == RecyclerView.NO_POSITION) continue

                // A group starts at its header - or, for headerless groups (e.g. the first rows of
                // Feature Hub), at the first visible row after nothing/a non-card view. Hidden (GONE)
                // rows such as the diagnostics dashboard don't count as neighbours either way.
                val first = isHeader(child) || startsGroup(parent, pos)
                val last = endsGroup(parent, adapter.itemCount, pos)
                val top = if (first) effectiveCornerRadius else innerRadius
                val bottom = if (last) effectiveCornerRadius else innerRadius

                val target = if (child.isPressed) 1f else 0f
                val current = progress[child] ?: 0f
                // Eased toward target (not a fixed linear step) so the morph decelerates into
                // place - reads as a soft, springy squish rather than a mechanical sweep, matching
                // the M3 Expressive motion language used elsewhere (overshoot on card entrance,
                // decelerate on the live drag reflow).
                val next =
                    when {
                        current == target -> target
                        else -> {
                            val stepped = current + (target - current) * EASE_FACTOR
                            if (kotlin.math.abs(target - stepped) < SNAP_EPSILON) target else stepped
                        }
                    }
                if (next != target) animating = true
                progress[child] = next

                val maxRadius = child.height / 2f

                fun morph(base: Float) = minOf(base + (pressedRadius - base) * next, maxRadius).coerceAtLeast(minOf(base, maxRadius))
                val radii = floatArrayOf(morph(top), morph(top), morph(bottom), morph(bottom))

                val previous = shapes[child]
                if (previous == null || !previous.contentEquals(radii)) {
                    shapes[child] = radii
                    child.outlineProvider = outlineProvider
                    child.clipToOutline = true
                    child.invalidateOutline()
                }

                rect.set(
                    child.left + child.translationX,
                    child.top + child.translationY,
                    child.right + child.translationX,
                    child.bottom + child.translationY,
                )
                path.rewind()
                path.addRoundRect(
                    rect,
                    floatArrayOf(radii[0], radii[0], radii[1], radii[1], radii[2], radii[2], radii[3], radii[3]),
                    android.graphics.Path.Direction.CW,
                )
                // Position 0 is the status banner — draw it with the secondary container
                // color so it reads as "live status" rather than a plain navigation card.
                c.drawPath(path, if (pos == 0 && !isHeader(child)) statusPaint else cardPaint)
                borderPaint?.let { border ->
                    // Inset by half the stroke so it sits inside the card, on the same shape.
                    val h = border.strokeWidth / 2f
                    rect.inset(h, h)
                    path.rewind()
                    path.addRoundRect(
                        rect,
                        floatArrayOf(
                            radii[0] - h,
                            radii[0] - h,
                            radii[1] - h,
                            radii[1] - h,
                            radii[2] - h,
                            radii[2] - h,
                            radii[3] - h,
                            radii[3] - h,
                        ).map { it.coerceAtLeast(0f) }.toFloatArray(),
                        android.graphics.Path.Direction.CW,
                    )
                    c.drawPath(path, border)
                }
            }
            if (animating) parent.postInvalidateOnAnimation()
        }

        override fun isHeader(view: View): Boolean = view.tag == "category_header"

        override fun shouldDecorate(view: View): Boolean =
            view.tag != "standalone_card" &&
                view.tag != "section_label" &&
                view !is com.google.android.material.card.MaterialCardView

        private fun followsSectionLabel(
            parent: RecyclerView,
            pos: Int,
        ): Boolean {
            var p = pos - 1
            while (p >= 0) {
                val prev = parent.findViewHolderForAdapterPosition(p)?.itemView ?: return false
                if (prev.visibility == View.GONE) {
                    p--
                    continue
                }
                return prev.tag == "section_label"
            }
            return false
        }

        /** True when no visible card row sits directly above [pos] (unknown/off-screen => mid-group). */
        private fun startsGroup(
            parent: RecyclerView,
            pos: Int,
        ): Boolean {
            var p = pos - 1
            while (p >= 0) {
                val prev = parent.findViewHolderForAdapterPosition(p)?.itemView ?: return false
                if (prev.visibility == View.GONE) {
                    p--
                    continue
                }
                return !shouldDecorate(prev)
            }
            return true
        }

        /** True when the next visible row is a header/non-card view, or there is none. */
        private fun endsGroup(
            parent: RecyclerView,
            itemCount: Int,
            pos: Int,
        ): Boolean {
            var q = pos + 1
            while (q < itemCount) {
                val next = parent.findViewHolderForAdapterPosition(q)?.itemView ?: return false
                if (next.visibility == View.GONE) {
                    q++
                    continue
                }
                return isHeader(next) || !shouldDecorate(next)
            }
            return true
        }

        private companion object {
            /** Fraction of the remaining distance to target closed per frame - exponential ease. */
            const val EASE_FACTOR = 0.3f

            /** Below this remaining distance, snap to target instead of asymptotically crawling. */
            const val SNAP_EPSILON = 0.01f
        }
    }
}

/**
 * Safe setter for Preference summary that prevents AndroidX's
 * `IllegalStateException: Preference already has a SummaryProvider set.` (#587).
 * When dynamic code overrides a preference's summary, any pre-existing SummaryProvider
 * (from XML `app:useSimpleSummaryProvider="true"` or programmatic setup) is cleared first.
 */
fun Preference.setCustomSummary(text: CharSequence?) {
    if (this.summaryProvider != null) {
        this.summaryProvider = null
    }
    this.summary = text
}

fun Preference.setCustomSummary(
    @StringRes resId: Int,
) {
    if (this.summaryProvider != null) {
        this.summaryProvider = null
    }
    this.setSummary(resId)
}
