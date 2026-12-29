package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.widget.FloatingNavBar
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Navigation bar editor. The bar itself is the editor, like Quick Settings tiles: drag its icons
 * to reorder, drag one off to remove it, tap one for a menu. Tabs that are off the bar wait in a
 * tray below. The rules (2 to 5 tabs, swap when full, undo) live in [NavEditState].
 */
class NavCustomizerSheet : BottomSheetDialogFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PreferenceComposeTheme { NavCustomizerContent() }
            }
        }

    override fun onStart() {
        super.onStart()
        // Open fully: the whole editor fits one screen, so there is nothing to collapse to.
        (dialog as? com.google.android.material.bottomsheet.BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
    }

    @Composable
    private fun NavCustomizerContent() {
        val view = LocalView.current
        val context = LocalContext.current
        val motionOn = remember { ShizukuSettings.getAnimationDurationScale() > 0f }

        var state by remember {
            mutableStateOf(
                NavEditState(
                    NavConfig(
                        keys = FloatingNavBar.getActiveTabs().map { it.key },
                        style = FloatingNavBar.getStyle(),
                        labelMode = ShizukuSettings.getFloatingNavLabelMode(),
                    ),
                ),
            )
        }
        // What the settings hold right now. Dragging changes [state] and writes once, on release.
        var written by remember { mutableStateOf(state.config) }
        // What just happened ("Hub removed"), shown under the bar for a moment.
        var notice by remember { mutableStateOf<String?>(null) }
        var dragHint by remember { mutableStateOf(DragHint.NONE) }

        LaunchedEffect(notice) {
            if (notice != null) {
                delay(NOTICE_MS)
                notice = null
            }
        }

        fun write() {
            val now = state.config
            if (now.keys != written.keys) FloatingNavBar.setActiveTabOrder(now.keys)
            if (now.style != written.style) FloatingNavBar.setStyle(now.style)
            if (now.labelMode != written.labelMode) ShizukuSettings.setFloatingNavLabelMode(now.labelMode)
            written = now
        }

        fun nameOf(key: String): String = FloatingNavBar.tabForKey(key)?.let { context.getString(it.titleRes) } ?: key

        fun message(change: NavChange): String =
            when (change) {
                is NavChange.Removed -> context.getString(R.string.nav_edit_removed, nameOf(change.key))
                is NavChange.Added -> context.getString(R.string.nav_edit_added, nameOf(change.key))
                is NavChange.Replaced -> context.getString(R.string.nav_edit_replaced, nameOf(change.added), nameOf(change.removed))
                NavChange.Reset -> context.getString(R.string.nav_edit_reset_done)
            }

        // TalkBack: "<Tab>, position N of M" after a move.
        fun announcePosition(key: String) {
            val pos = state.keys.indexOf(key)
            if (pos < 0) return
            @Suppress("DEPRECATION")
            view.announceForAccessibility(context.getString(R.string.nav_edit_moved_announce, nameOf(key), pos + 1, state.keys.size))
        }

        fun apply(next: NavEditState) {
            val previous = state
            state = next
            write()
            val change = next.lastChange
            if (change != null && next.undoStack !== previous.undoStack) notice = message(change)
        }

        fun cancelReplace() {
            state = state.cancelReplace()
        }

        // Back during a swap only cancels the swap. Compose's BackHandler listens to the activity
        // and never hears it here, so this goes on the dialog; the sheet's own back handling, which
        // would close it, is off meanwhile.
        val swapping = state.pendingReplace != null
        DisposableEffect(swapping) {
            val callback =
                object : OnBackPressedCallback(swapping) {
                    override fun handleOnBackPressed() = cancelReplace()
                }
            isCancelable = !swapping
            (dialog as? ComponentDialog)?.onBackPressedDispatcher?.addCallback(callback)
            onDispose {
                callback.remove()
                isCancelable = true
            }
        }

        val defaults =
            NavConfig(
                keys = FloatingNavBar.DEFAULT_TABS,
                style = FloatingNavBar.STYLE_DOCKED,
                labelMode = "labeled",
            )
        val allTabs =
            FloatingNavBar.ALL_TABS.filter {
                it.key != "plugins" || ShizukuSettings.isExperimentalModulesPluginsEnabled()
            }
        val pendingName = state.pendingReplace?.let { nameOf(it) }
        val replacing = pendingName != null

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .pointerInput(replacing) {
                        // A tap on empty space leaves the "Replace which?" state.
                        if (replacing) detectTapGestures { cancelReplace() }
                    },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.settings_surface_nav_bar_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                // Always there, so the title never moves when the first change is made.
                TextButton(
                    enabled = state.canUndo,
                    onClick = {
                        HapticUtils.tap(view)
                        notice = null
                        state = state.undo()
                        write()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.nav_edit_undo)) }
                TextButton(
                    onClick = {
                        HapticUtils.tap(view)
                        apply(state.reset(defaults))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.nav_edit_reset)) }
            }

            EditableBar(
                state = state,
                motionOn = motionOn,
                // While dragging, icons swap locally; the real bar is rebuilt once, on release.
                onDragMove = { key, to ->
                    HapticUtils.segmentTick(view)
                    state = state.move(state.keys.indexOf(key), to)
                },
                onDragEnd = { key ->
                    if (state.keys != written.keys) {
                        write()
                        announcePosition(key)
                    }
                },
                onMove = { key, to ->
                    HapticUtils.segmentTick(view)
                    state = state.move(state.keys.indexOf(key), to)
                    write()
                    announcePosition(key)
                },
                onRemove = { key ->
                    HapticUtils.tap(view)
                    apply(state.remove(key))
                },
                onReplace = { key ->
                    HapticUtils.segmentTick(view)
                    apply(state.replace(key))
                },
                onDragHint = { dragHint = it },
            )

            HintLine(
                text =
                    when {
                        dragHint == DragHint.LET_GO -> stringResource(R.string.nav_edit_let_go)
                        dragHint == DragHint.MIN_TABS -> stringResource(R.string.nav_edit_min_tabs)
                        pendingName != null -> stringResource(R.string.nav_edit_replace_prompt, pendingName)
                        else -> notice ?: stringResource(R.string.nav_edit_hint)
                    },
                emphasized = dragHint != DragHint.NONE || replacing || notice != null,
                onCancel = if (replacing) ({ cancelReplace() }) else null,
            )

            Column(
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        // Only needed in landscape or with very large text.
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
            ) {
                SheetSectionLabel(stringResource(R.string.nav_edit_tray_title))
                TabTray(
                    tabs = allTabs.filter { it.key !in state.keys },
                    slots = allTabs.size - NavEditState.MIN_TABS,
                    barTabs = state.keys.mapNotNull { FloatingNavBar.tabForKey(it) },
                    barFull = state.isFull,
                    pendingKey = state.pendingReplace,
                    onTap = { key ->
                        HapticUtils.tap(view)
                        if (state.pendingReplace == key) cancelReplace() else apply(state.add(key))
                    },
                    onReplaceTarget = { key, target -> apply(state.add(key).replace(target)) },
                )
                Spacer(Modifier.height(12.dp))
                LookMenus(
                    config = state.config,
                    onLabelMode = { apply(state.withLabelMode(it)) },
                    onStyle = { apply(state.withStyle(it)) },
                )
            }
        }
    }

    private enum class DragHint { NONE, LET_GO, MIN_TABS }

    /** The bar, drawn large in the chosen style. Its icons are the controls. */
    @Composable
    private fun EditableBar(
        state: NavEditState,
        motionOn: Boolean,
        onDragMove: (String, Int) -> Unit,
        onDragEnd: (String) -> Unit,
        onMove: (String, Int) -> Unit,
        onRemove: (String) -> Unit,
        onReplace: (String) -> Unit,
        onDragHint: (DragHint) -> Unit,
    ) {
        val view = LocalView.current
        val scope = rememberCoroutineScope()
        val style = state.config.style
        val barShape =
            when (style) {
                FloatingNavBar.STYLE_DOCKED -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                FloatingNavBar.STYLE_CAPSULE -> CircleShape
                FloatingNavBar.STYLE_COMPACT -> RoundedCornerShape(24.dp)
                else -> RoundedCornerShape(32.dp)
            }
        val barWidth =
            when (style) {
                FloatingNavBar.STYLE_COMPACT -> 300.dp
                FloatingNavBar.STYLE_CAPSULE -> 340.dp
                else -> 440.dp
            }
        val replacing = state.pendingReplace != null
        val wiggle = if (replacing && motionOn) rememberWiggle() else 0f
        // On screen, a step to the right is a step back in the list for right-to-left languages.
        val dir = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1

        var rowSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        var activeKey by remember { mutableStateOf<String?>(null) }
        var lifted by remember { mutableStateOf(false) }
        var outside by remember { mutableStateOf(false) }
        var dragX by remember { mutableFloatStateOf(0f) }
        var dragY by remember { mutableFloatStateOf(0f) }
        var settle by remember { mutableStateOf<Job?>(null) }
        var menuKey by remember { mutableStateOf<String?>(null) }

        // The gesture block outlives recompositions, so it reads the live values.
        val live by rememberUpdatedState(state)
        val slot = if (state.keys.isEmpty()) 0f else rowSize.width.toFloat() / state.keys.size
        val liveSlot by rememberUpdatedState(slot)
        val liveDir by rememberUpdatedState(dir)
        val liveMove by rememberUpdatedState(onDragMove)
        val liveEnd by rememberUpdatedState(onDragEnd)
        val liveRemove by rememberUpdatedState(onRemove)

        fun lift(key: String): Boolean {
            if (lifted) return false
            settle?.cancel()
            activeKey = key
            dragX = 0f
            dragY = 0f
            lifted = true
            HapticUtils.dragStart(view)
            return true
        }

        fun dragBy(
            key: String,
            by: Offset,
        ) {
            dragX += by.x
            dragY += by.y
            val nowOutside = abs(dragY) > rowSize.height * OUTSIDE_FRACTION
            if (nowOutside != outside) {
                outside = nowOutside
                if (nowOutside) HapticUtils.gestureThreshold(view) else HapticUtils.gestureThresholdRelease(view)
                onDragHint(
                    when {
                        !nowOutside -> DragHint.NONE
                        live.canRemove -> DragHint.LET_GO
                        else -> DragHint.MIN_TABS
                    },
                )
            }
            if (outside || liveSlot <= 0f) return
            // One move per event: the next event sees the new order.
            val index = live.keys.indexOf(key)
            val forward = dragX * liveDir
            val step =
                if (forward > liveSlot / 2f) {
                    1
                } else if (forward < -liveSlot / 2f) {
                    -1
                } else {
                    0
                }
            if (step != 0 && index + step in live.keys.indices) {
                dragX -= step * liveSlot * liveDir
                liveMove(key, index + step)
            }
        }

        fun drop(
            key: String,
            cancelled: Boolean,
        ) {
            if (!lifted) return
            val remove = outside && !cancelled && live.canRemove
            lifted = false
            outside = false
            onDragHint(DragHint.NONE)
            HapticUtils.gestureEnd(view)
            if (remove) {
                activeKey = null
                liveRemove(key)
                return
            }
            liveEnd(key)
            settle =
                scope.launch {
                    if (motionOn) {
                        val fromX = dragX
                        val fromY = dragY
                        animate(1f, 0f, animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium)) { v, _ ->
                            dragX = fromX * v
                            dragY = fromY * v
                        }
                    }
                    dragX = 0f
                    dragY = 0f
                    activeKey = null
                }
        }

        Box(
            // Above the rest of the sheet, so an icon dragged off the bar stays visible.
            modifier = Modifier.fillMaxWidth().zIndex(1f).padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.widthIn(max = barWidth).fillMaxWidth()) {
                // The background is its own layer: a Surface around the icons would clip a dragged one.
                Surface(
                    modifier = Modifier.matchParentSize(),
                    shape = barShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {}
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .onSizeChanged { rowSize = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val selectedKey = if ("home" in state.keys) "home" else state.keys.first()
                    state.keys.forEachIndexed { index, tabKey ->
                        val tab = FloatingNavBar.tabForKey(tabKey) ?: return@forEachIndexed
                        // Keyed on the tab so an icon keeps its drag as it changes slot.
                        key(tabKey) {
                            val active = activeKey == tabKey
                            // The others spring into their new slot, starting from the one they left.
                            val shownIndex by animateFloatAsState(
                                targetValue = index.toFloat(),
                                animationSpec = if (motionOn && !active) spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow) else snap(),
                                label = "navSlot",
                            )
                            BarTab(
                                tab = tab,
                                index = index,
                                count = state.keys.size,
                                selected = tabKey == selectedKey,
                                showLabel =
                                    when (state.config.labelMode) {
                                        "labeled" -> true
                                        "unlabeled" -> false
                                        else -> tabKey == selectedKey
                                    },
                                compact = style == FloatingNavBar.STYLE_COMPACT,
                                replacing = replacing,
                                lifted = active && lifted,
                                removing = active && outside && state.canRemove,
                                canRemove = state.canRemove,
                                motionOn = motionOn,
                                dir = dir,
                                menuOpen = menuKey == tabKey,
                                onMenu = { open -> menuKey = if (open) tabKey else null },
                                onMove = { to -> onMove(tabKey, to) },
                                onRemove = { onRemove(tabKey) },
                                onReplace = { onReplace(tabKey) },
                                gestures =
                                    if (replacing) {
                                        Modifier
                                    } else {
                                        Modifier.pointerInput(tabKey) {
                                            detectTabDrag(
                                                view = view,
                                                onLift = { lift(tabKey) },
                                                onDrag = { dragBy(tabKey, it) },
                                                onDrop = { moved ->
                                                    drop(tabKey, cancelled = false)
                                                    // Held and let go without moving: the menu, like a launcher icon.
                                                    if (!moved) menuKey = tabKey
                                                },
                                                onCancel = { drop(tabKey, cancelled = true) },
                                            )
                                        }
                                    },
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .zIndex(if (active) 1f else 0f)
                                        .graphicsLayer {
                                            translationX = if (active) dragX else (shownIndex - index) * slot * dir
                                            translationY = if (active) dragY else 0f
                                            rotationZ = if (index % 2 == 0) wiggle else -wiggle
                                        },
                            )
                        }
                    }
                }
            }
        }
    }

    /** One icon on the bar: tap or hold for the menu, drag to move, or tap to swap while replacing. */
    @Composable
    private fun BarTab(
        tab: FloatingNavBar.TabSpec,
        index: Int,
        count: Int,
        selected: Boolean,
        showLabel: Boolean,
        compact: Boolean,
        replacing: Boolean,
        lifted: Boolean,
        removing: Boolean,
        canRemove: Boolean,
        motionOn: Boolean,
        dir: Int,
        menuOpen: Boolean,
        onMenu: (Boolean) -> Unit,
        onMove: (Int) -> Unit,
        onRemove: () -> Unit,
        onReplace: () -> Unit,
        gestures: Modifier,
        modifier: Modifier,
    ) {
        val title = stringResource(tab.titleRes)
        val position = stringResource(R.string.nav_edit_position, index + 1, count)
        val moveLeft = stringResource(R.string.nav_edit_move_left)
        val moveRight = stringResource(R.string.nav_edit_move_right)
        val moveStart = stringResource(R.string.nav_customizer_cd_move_start)
        val moveEnd = stringResource(R.string.nav_customizer_cd_move_end)
        val removeLabel = stringResource(R.string.nav_edit_cd_remove_tab, title)
        val clickLabel = if (replacing) stringResource(R.string.nav_edit_replace_action, title) else stringResource(R.string.nav_edit_options)
        val left = index - dir
        val right = index + dir
        val last = count - 1

        // Only the actions that make sense here. Everything works without dragging.
        val actions =
            if (replacing) {
                emptyList()
            } else {
                buildList {
                    fun action(
                        label: String,
                        run: () -> Unit,
                    ) = add(
                        CustomAccessibilityAction(label) {
                            run()
                            true
                        },
                    )
                    if (left in 0..last) action(moveLeft) { onMove(left) }
                    if (right in 0..last) action(moveRight) { onMove(right) }
                    if (index > 1) action(moveStart) { onMove(0) }
                    if (index < last - 1) action(moveEnd) { onMove(last) }
                    if (canRemove) action(removeLabel, onRemove)
                }
            }

        val scale by animateFloatAsState(
            targetValue = if (lifted) 1.15f else 1f,
            animationSpec = if (motionOn) spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium) else snap(),
            label = "navLift",
        )
        val colors = MaterialTheme.colorScheme
        val pill =
            when {
                removing -> colors.errorContainer
                replacing || lifted -> colors.tertiaryContainer
                selected -> colors.secondaryContainer
                else -> Color.Transparent
            }
        val tint =
            when {
                removing -> colors.onErrorContainer
                replacing || lifted -> colors.onTertiaryContainer
                selected -> colors.onSecondaryContainer
                else -> colors.onSurfaceVariant
            }

        Box(modifier = modifier) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (compact) 76.dp else 88.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .semantics {
                            contentDescription = title
                            stateDescription = position
                            customActions = actions
                        }.onPreviewKeyEvent { event ->
                            if (replacing || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            // Alt+arrow is always taken, even at the ends, or it would move the focus off this tab.
                            when {
                                event.isAltPressed && event.key == Key.DirectionLeft -> {
                                    if (left in 0..last) onMove(left)
                                    true
                                }
                                event.isAltPressed && event.key == Key.DirectionRight -> {
                                    if (right in 0..last) onMove(right)
                                    true
                                }
                                (event.key == Key.Delete || event.key == Key.Backspace) && canRemove -> {
                                    onRemove()
                                    true
                                }
                                else -> false
                            }
                        }.clickable(onClickLabel = clickLabel, role = Role.Button) {
                            if (replacing) onReplace() else onMenu(true)
                        }
                        // Inside the click: it sees touches first and takes over once a drag starts.
                        .then(gestures)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .widthIn(max = if (compact) 48.dp else 60.dp)
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(pill),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(tab.iconRes),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(if (compact) 24.dp else 28.dp),
                    )
                }
                if (showLabel) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                DropdownMenuItem(
                    text = { Text(moveLeft) },
                    enabled = left in 0..last,
                    onClick = {
                        onMenu(false)
                        onMove(left)
                    },
                )
                DropdownMenuItem(
                    text = { Text(moveRight) },
                    enabled = right in 0..last,
                    onClick = {
                        onMenu(false)
                        onMove(right)
                    },
                )
                DropdownMenuItem(
                    text = { Text(removeLabel) },
                    enabled = canRemove,
                    onClick = {
                        onMenu(false)
                        onRemove()
                    },
                )
            }
        }
    }

    /**
     * Lifts a tab as soon as the finger moves, or after a hold. A plain tap is left to the
     * clickable around it. The sheet is told to keep its hands off, or it would take a downward drag.
     */
    private suspend fun PointerInputScope.detectTabDrag(
        view: View,
        onLift: () -> Boolean,
        onDrag: (Offset) -> Unit,
        onDrop: (moved: Boolean) -> Unit,
        onCancel: () -> Unit,
    ) = awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        view.parent?.requestDisallowInterceptTouchEvent(true)
        var travelled = Offset.Zero
        var tapped = false
        var moved =
            try {
                withTimeout(viewConfiguration.longPressTimeoutMillis) {
                    val past =
                        awaitTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume()
                            travelled = over
                        }
                    tapped = past == null
                    past != null
                }
            } catch (_: PointerEventTimeoutCancellationException) {
                false
            }
        if (tapped || !onLift()) return@awaitEachGesture
        var dropped = false
        try {
            if (moved) onDrag(travelled)
            val released =
                drag(down.id) { change ->
                    val by = change.positionChange()
                    change.consume()
                    if (moved) {
                        onDrag(by)
                    } else {
                        travelled += by
                        if (travelled.getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            onDrag(travelled)
                        }
                    }
                }
            // Take the release too, so the clickable doesn't count it as a tap.
            currentEvent.changes.forEach { it.consume() }
            if (released) {
                dropped = true
                onDrop(moved)
            }
        } finally {
            if (!dropped) onCancel()
        }
    }

    /** One line under the bar that says what to do, or what just happened. Its height never changes. */
    @Composable
    private fun HintLine(
        text: String,
        emphasized: Boolean,
        onCancel: (() -> Unit)?,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = text,
                style = if (emphasized) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .semantics { if (emphasized) liveRegion = LiveRegionMode.Polite },
            )
            if (onCancel != null) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        }
    }

    /** Tabs that are off the bar. Room for every one that could be here, so the sheet never jumps. */
    @Composable
    private fun TabTray(
        tabs: List<FloatingNavBar.TabSpec>,
        slots: Int,
        barTabs: List<FloatingNavBar.TabSpec>,
        barFull: Boolean,
        pendingKey: String?,
        onTap: (String) -> Unit,
        onReplaceTarget: (String, String) -> Unit,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            val tileWidth = 72.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
            val columns = (maxWidth / tileWidth).toInt().coerceIn(2, slots.coerceAtLeast(2))
            Column {
                (0 until slots).chunked(columns).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        row.forEach { i ->
                            val tab = tabs.getOrNull(i)
                            key(tab?.key ?: i) {
                                TrayTile(
                                    tab = tab,
                                    barTabs = barTabs,
                                    barFull = barFull,
                                    pending = tab != null && tab.key == pendingKey,
                                    onTap = { tab?.let { onTap(it.key) } },
                                    onReplaceTarget = { target -> tab?.let { onReplaceTarget(it.key, target) } },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }

    /** One tray tile; a null [tab] only keeps the space. */
    @Composable
    private fun TrayTile(
        tab: FloatingNavBar.TabSpec?,
        barTabs: List<FloatingNavBar.TabSpec>,
        barFull: Boolean,
        pending: Boolean,
        onTap: () -> Unit,
        onReplaceTarget: (String) -> Unit,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        val title = tab?.let { stringResource(it.titleRes) }.orEmpty()
        val about = tab?.let { stringResource(it.descRes) }.orEmpty()
        val clickLabel =
            if (barFull) stringResource(R.string.nav_edit_cd_replace_with, title) else stringResource(R.string.nav_customizer_cd_add)
        // TalkBack: with a full bar, one "Replace <tab>" action per tab swaps in a single step.
        val swapActions =
            if (barFull && tab != null) {
                barTabs.map { target ->
                    CustomAccessibilityAction(
                        context.getString(R.string.nav_edit_replace_action, context.getString(target.titleRes)),
                    ) {
                        onReplaceTarget(target.key)
                        true
                    }
                }
            } else {
                emptyList()
            }
        val colors = MaterialTheme.colorScheme
        Column(
            modifier =
                modifier
                    .clip(RoundedCornerShape(20.dp))
                    .then(
                        if (tab == null) {
                            Modifier.alpha(0f).clearAndSetSemantics { }
                        } else {
                            Modifier
                                .semantics {
                                    customActions = swapActions
                                    stateDescription = about
                                }.clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onTap)
                        },
                    ).padding(horizontal = 2.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(modifier = Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                Box(
                    modifier =
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(if (pending) colors.tertiaryContainer else colors.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (tab != null) {
                        Icon(
                            painter = painterResource(tab.iconRes),
                            contentDescription = null,
                            tint = if (pending) colors.onTertiaryContainer else colors.onSurfaceVariant,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(if (barFull) R.drawable.ic_swap_horiz_24 else R.drawable.ic_add_24),
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    /** Labels and Style, side by side; stacked when the text is too large for that. */
    @Composable
    private fun LookMenus(
        config: NavConfig,
        onLabelMode: (String) -> Unit,
        onStyle: (String) -> Unit,
    ) {
        val labels: @Composable (Modifier) -> Unit = { modifier ->
            LookMenu(
                title = stringResource(R.string.nav_edit_labels),
                entries = stringArrayResource(R.array.floating_nav_label_modes).toList(),
                values = stringArrayResource(R.array.floating_nav_label_modes_value).toList(),
                value = config.labelMode,
                onPick = onLabelMode,
                modifier = modifier,
            )
        }
        val styles: @Composable (Modifier) -> Unit = { modifier ->
            LookMenu(
                title = stringResource(R.string.settings_floating_nav_style_title),
                entries = stringArrayResource(R.array.floating_nav_styles).toList(),
                values = stringArrayResource(R.array.floating_nav_styles_value).toList(),
                value = config.style,
                onPick = onStyle,
                modifier = modifier,
            )
        }
        if (LocalDensity.current.fontScale > 1.4f) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels(Modifier.fillMaxWidth())
                styles(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels(Modifier.weight(1f))
                styles(Modifier.weight(1f))
            }
        }
    }

    @Composable
    private fun LookMenu(
        title: String,
        entries: List<String>,
        values: List<String>,
        value: String,
        onPick: (String) -> Unit,
        modifier: Modifier,
    ) {
        val view = LocalView.current
        var open by remember { mutableStateOf(false) }
        Box(modifier = modifier) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable(role = Role.DropdownList) { open = true }
                        .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        entries.getOrNull(values.indexOf(value)).orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_outline_expand_more_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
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
                            HapticUtils.segmentTick(view)
                            onPick(v)
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun rememberWiggle(): Float {
        val transition = rememberInfiniteTransition(label = "navReplaceWiggle")
        val angle by transition.animateFloat(
            initialValue = -2.5f,
            targetValue = 2.5f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = ShizukuSettings.scaledAnimationDuration(120L).toInt().coerceAtLeast(1)),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "navReplaceWiggleAngle",
        )
        return angle
    }

    companion object {
        private const val TAG = "nav_customizer_sheet"
        private const val NOTICE_MS = 4000L

        /** How far off the bar, in bar heights, an icon must be dragged to come off. */
        private const val OUTSIDE_FRACTION = 0.75f

        fun show(fm: FragmentManager) {
            if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
            NavCustomizerSheet().show(fm, TAG)
        }
    }
}
