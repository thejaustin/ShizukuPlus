package af.shizuku.manager.widget

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.settings.NavChange
import af.shizuku.manager.settings.NavConfig
import af.shizuku.manager.settings.NavEditState
import af.shizuku.manager.settings.PreferenceComposeTheme
import af.shizuku.manager.utils.HapticUtils
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.children
import kotlinx.coroutines.delay

/**
 * Editing the navigation bar on the bar itself. The real bar lifts a little, the page behind it
 * dims, tabs that are off the bar float above it as bubbles, and Labels, Style, Undo and Done sit
 * below it. [FloatingNavBar] owns the bar and its drags; this holds the edit ([NavEditState]) and
 * draws everything around the bar.
 */
internal class NavBarEditor(
    val activity: ComponentActivity,
    restored: NavEditState? = null,
) {
    enum class DragHint { NONE, LET_GO, MIN_TABS }

    var state by mutableStateOf(
        restored ?: NavEditState(
            NavConfig(
                keys = FloatingNavBar.getActiveTabs().map { it.key },
                style = FloatingNavBar.getStyle(),
                labelMode = ShizukuSettings.getFloatingNavLabelMode(),
            ),
        ),
    )
        private set

    var dragHint by mutableStateOf(DragHint.NONE)

    /** What just happened ("Hub removed"), shown above the bubbles for a moment. */
    private var notice by mutableStateOf<String?>(null)

    /** The system navigation bar under the buttons, and the bar's own height, in pixels. */
    var bottomInset by mutableIntStateOf(0)
    var barHeight by mutableIntStateOf(0)
    private var controlsHeight by mutableIntStateOf(0)

    /** How far above the screen edge the bar sits while it is edited. */
    val barMargin: Int get() = bottomInset + controlsHeight

    private val shown = MutableTransitionState(false)
    private var overlay: ComposeView? = null
    private val hiddenFromA11y = mutableMapOf<View, Int>()

    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelReplaceOrFinish()
        }

    fun attach(content: ViewGroup) {
        content.children.filter { it.id != R.id.floating_nav_root }.forEach {
            hiddenFromA11y[it] = it.importantForAccessibility
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        overlay =
            ComposeView(activity).also { view ->
                view.id = R.id.floating_nav_editor
                ViewCompat.setAccessibilityPaneTitle(view, activity.getString(R.string.nav_customizer_title))
                view.setContent { PreferenceComposeTheme { Overlay() } }
                content.addView(
                    view,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
        shown.targetState = true
        activity.onBackPressedDispatcher.addCallback(backCallback)
    }

    /** Fades the surroundings away. The bar settles back by itself once the editor is gone. */
    fun detach() {
        backCallback.remove()
        hiddenFromA11y.forEach { (view, before) -> view.importantForAccessibility = before }
        hiddenFromA11y.clear()
        val view = overlay ?: return
        overlay = null
        // Touches go to the page at once; only the picture lingers.
        view.setOnTouchListener { _, _ -> false }
        view
            .animate()
            .alpha(0f)
            .setDuration(ShizukuSettings.scaledAnimationDuration(160))
            .withEndAction { (view.parent as? ViewGroup)?.removeView(view) }
            .start()
    }

    fun nameOf(key: String): String = FloatingNavBar.tabForKey(key)?.let { activity.getString(it.titleRes) } ?: key

    fun apply(next: NavEditState) {
        val previous = state
        state = next
        write(previous.config, next.config)
        val change = next.lastChange
        notice = if (change != null && next.undoStack !== previous.undoStack) message(change) else null
        FloatingNavBar.onEditStateChanged(this)
    }

    fun remove(key: String) = apply(state.remove(key))

    fun move(
        from: Int,
        to: Int,
    ) = apply(state.move(from, to))

    /** Finishes a swap on a full bar. False when no tab is waiting for a slot. */
    fun replaceWith(key: String): Boolean {
        if (state.pendingReplace == null) return false
        apply(state.replace(key))
        return true
    }

    private fun cancelReplaceOrFinish() {
        if (state.pendingReplace != null) apply(state.cancelReplace()) else FloatingNavBar.finishEditing()
    }

    private fun write(
        before: NavConfig,
        now: NavConfig,
    ) {
        if (now.keys != before.keys) FloatingNavBar.setActiveTabOrder(now.keys)
        if (now.style != before.style) FloatingNavBar.setStyle(now.style)
        if (now.labelMode != before.labelMode) ShizukuSettings.setFloatingNavLabelMode(now.labelMode)
    }

    private fun message(change: NavChange): String? =
        when (change) {
            is NavChange.Removed -> activity.getString(R.string.nav_edit_removed, nameOf(change.key))
            is NavChange.Added -> activity.getString(R.string.nav_edit_added, nameOf(change.key))
            is NavChange.Replaced -> activity.getString(R.string.nav_edit_replaced, nameOf(change.added), nameOf(change.removed))
            is NavChange.Moved ->
                activity.getString(
                    R.string.nav_edit_moved_announce,
                    nameOf(change.key),
                    state.keys.indexOf(change.key) + 1,
                    state.keys.size,
                )
            NavChange.Reset -> activity.getString(R.string.nav_edit_reset_done)
        }

    @Composable
    private fun Overlay() {
        val density = LocalDensity.current
        LaunchedEffect(notice) {
            if (notice != null) {
                delay(NOTICE_MS)
                notice = null
            }
        }
        AnimatedVisibility(visibleState = shown, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    // Darkest behind the hint and the bubbles, so the page never reads through them.
                    .background(
                        Brush.verticalGradient(
                            0f to MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_TOP),
                            0.6f to MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_BOTTOM),
                        ),
                    )
                    // A tap beside the bar leaves the swap first, then the editor, like Back.
                    .pointerInput(Unit) { detectTapGestures { cancelReplaceOrFinish() } },
            ) {
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = with(density) { (barMargin + barHeight).toDp() } + 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HintRow()
                    Bubbles()
                }
                Controls(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = with(density) { bottomInset.toDp() })
                        .onSizeChanged {
                            if (it.height != controlsHeight) {
                                controlsHeight = it.height
                                FloatingNavBar.onEditorMarginChanged(this@NavBarEditor)
                            }
                        },
                )
            }
        }
    }

    @Composable
    private fun HintRow() {
        val pending = state.pendingReplace
        val text =
            when {
                dragHint == DragHint.LET_GO -> stringResource(R.string.nav_edit_let_go)
                dragHint == DragHint.MIN_TABS -> stringResource(R.string.nav_edit_min_tabs)
                pending != null -> stringResource(R.string.nav_edit_replace_prompt, nameOf(pending))
                else -> notice ?: stringResource(R.string.nav_edit_hint)
            }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            TextButton(
                onClick = {
                    overlay?.let { HapticUtils.tap(it) }
                    apply(
                        state.reset(
                            NavConfig(FloatingNavBar.DEFAULT_TABS, FloatingNavBar.STYLE_DOCKED, "labeled"),
                        ),
                    )
                },
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.nav_edit_reset)) }
        }
    }

    /** The tabs that are off the bar. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Bubbles() {
        val off =
            FloatingNavBar.ALL_TABS.filter {
                it.key !in state.keys && (it.key != "plugins" || ShizukuSettings.isExperimentalModulesPluginsEnabled())
            }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).animateContentSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            off.forEach { tab ->
                key(tab.key) {
                    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
                    // Rises off the bar, where a tab that was just removed came from.
                    AnimatedVisibility(
                        visibleState = appear,
                        enter =
                            fadeIn() + scaleIn(MaterialTheme.motionScheme.fastSpatialSpec(), initialScale = 0.6f) +
                                slideInVertically(MaterialTheme.motionScheme.fastSpatialSpec()) { it },
                    ) { Bubble(tab) }
                }
            }
        }
    }

    @Composable
    private fun Bubble(tab: FloatingNavBar.TabSpec) {
        val waiting = state.pendingReplace == tab.key
        val name = stringResource(tab.titleRes)
        val action =
            if (state.isFull) {
                stringResource(R.string.nav_edit_cd_replace_with, name)
            } else {
                stringResource(R.string.nav_edit_cd_add_tab, name)
            }
        Surface(
            onClick = {
                overlay?.let { HapticUtils.tap(it) }
                apply(if (waiting) state.cancelReplace() else state.add(tab.key))
            },
            shape = MaterialTheme.shapes.extraLarge,
            color = if (waiting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (waiting) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier =
                Modifier
                    .padding(vertical = 4.dp)
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = action
                        selected = waiting
                    },
        ) {
            Row(
                modifier = Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_add_24), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(tab.iconRes), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                // The bubble itself is announced as "Add <name>".
                Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }

    /** Labels, Style, Undo, Done. Wraps when the text is too large for one row. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Controls(modifier: Modifier) {
        FlowRow(
            modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            LookMenu(
                title = stringResource(R.string.nav_edit_labels),
                entries = stringArrayResource(R.array.floating_nav_label_modes),
                values = stringArrayResource(R.array.floating_nav_label_modes_value),
                value = state.config.labelMode,
            ) { apply(state.withLabelMode(it)) }
            LookMenu(
                title = stringResource(R.string.settings_floating_nav_style_title),
                entries = stringArrayResource(R.array.floating_nav_styles),
                values = stringArrayResource(R.array.floating_nav_styles_value),
                value = state.config.style,
            ) { apply(state.withStyle(it)) }
            FilledTonalButton(
                enabled = state.canUndo,
                onClick = {
                    overlay?.let { HapticUtils.tap(it) }
                    apply(state.undo())
                },
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        // The default disabled colours are see-through: they vanish on the dimmed page,
                        // and its text shows through the button.
                        disabledContainerColor =
                            MaterialTheme.colorScheme.surfaceContainerHigh
                                .copy(alpha = 0.5f)
                                .compositeOver(Color.Black),
                        disabledContentColor = Color.White.copy(alpha = 0.6f),
                    ),
                contentPadding = CONTROL_PADDING,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.nav_edit_undo)) }
            Button(
                onClick = {
                    overlay?.let { HapticUtils.tap(it) }
                    FloatingNavBar.finishEditing()
                },
                contentPadding = CONTROL_PADDING,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.home_edit_mode_done), textAlign = TextAlign.Center) }
        }
    }

    @Composable
    private fun LookMenu(
        title: String,
        entries: Array<String>,
        values: Array<String>,
        value: String,
        onPick: (String) -> Unit,
    ) {
        var open by remember { mutableStateOf(false) }
        Box {
            FilledTonalButton(
                onClick = { open = true },
                contentPadding = CONTROL_PADDING,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(title) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                values.forEachIndexed { i, v ->
                    DropdownMenuItem(
                        text = { Text(entries.getOrNull(i) ?: v) },
                        trailingIcon =
                            if (v == value) {
                                { Icon(painterResource(R.drawable.ic_check_24), contentDescription = null, modifier = Modifier.size(20.dp)) }
                            } else {
                                null
                            },
                        modifier = Modifier.semantics { selected = v == value },
                        onClick = {
                            open = false
                            overlay?.let { HapticUtils.segmentTick(it) }
                            onPick(v)
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val NOTICE_MS = 4000L
        const val SCRIM_TOP = 0.5f
        const val SCRIM_BOTTOM = 0.88f
        val CONTROL_PADDING = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    }
}
