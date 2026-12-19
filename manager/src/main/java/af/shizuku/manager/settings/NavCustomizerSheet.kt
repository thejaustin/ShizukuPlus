package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.widget.FloatingNavBar
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

/**
 * Bottom sheet allowing users to customize and reorder navigation bar destinations (2 to 5 items),
 * with real-time live preview, position swap controls, and quick presets (e.g. Home in the Center).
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
                PreferenceComposeTheme {
                    // BackHandler must register on the dialog's dispatcher: the default owner is
                    // the activity, which never sees back while the sheet has focus, so back
                    // closed the whole sheet instead of only cancelling the replace step.
                    val owner = dialog as? androidx.activity.ComponentDialog
                    if (owner != null) {
                        CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                            NavCustomizerContent()
                        }
                    } else {
                        NavCustomizerContent()
                    }
                }
            }
        }

    override fun onStart() {
        super.onStart()
        // Open fully: the pinned preview and the list need the room, and the snackbar sits at the bottom.
        (dialog as? com.google.android.material.bottomsheet.BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
    }

    @Composable
    private fun NavCustomizerContent() {
        val view = LocalView.current
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val snackbarHost = remember { SnackbarHostState() }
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
                NavChange.Preset -> context.getString(R.string.nav_edit_preset_applied)
                NavChange.Reset -> context.getString(R.string.nav_edit_reset_done)
            }

        fun apply(next: NavEditState) {
            val previous = state
            state = next
            write()
            val change = next.lastChange
            if (change != null && next.undoStack !== previous.undoStack) {
                val text = message(change)
                scope.launch {
                    snackbarHost.currentSnackbarData?.dismiss()
                    val result =
                        snackbarHost.showSnackbar(
                            message = text,
                            actionLabel = context.getString(R.string.nav_edit_undo),
                            withDismissAction = false,
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        HapticUtils.tap(view)
                        val undone = state.undo()
                        state = undone
                        write()
                    }
                }
            }
        }

        fun cancelReplace() {
            if (state.pendingReplace != null) state = state.cancelReplace()
        }

        BackHandler(enabled = state.pendingReplace != null) { cancelReplace() }

        val defaults =
            NavConfig(
                keys = FloatingNavBar.PRESET_DEFAULT_4,
                style = FloatingNavBar.STYLE_DOCKED,
                labelMode = "labeled",
            )

        val allTabs =
            FloatingNavBar.ALL_TABS.filter {
                it.key != "plugins" || ShizukuSettings.isExperimentalModulesPluginsEnabled()
            }
        val activeKeys = state.keys
        val availableTabs = allTabs.filter { it.key !in activeKeys }
        val pending = state.pendingReplace?.let { FloatingNavBar.tabForKey(it) }
        val replacing = pending != null

        val labelEntries = stringArrayResource(R.array.floating_nav_label_modes).toList()
        val labelValues = stringArrayResource(R.array.floating_nav_label_modes_value).toList()
        val styleEntries = stringArrayResource(R.array.floating_nav_styles).toList()
        val styleValues = stringArrayResource(R.array.floating_nav_styles_value).toList()

        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
                // Header: title with Undo / Reset. Stays put together with the preview below it.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.nav_customizer_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            stringResource(R.string.nav_customizer_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AnimatedVisibility(visible = state.canUndo) {
                        TextButton(
                            onClick = {
                                HapticUtils.tap(view)
                                snackbarHost.currentSnackbarData?.dismiss()
                                state = state.undo()
                                write()
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.nav_edit_undo)) }
                    }
                    TextButton(
                        onClick = {
                            HapticUtils.tap(view)
                            apply(state.reset(defaults))
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.nav_edit_reset)) }
                }

                // Pinned live preview of the real bar: it reads the same state the sheet writes.
                LiveBarPreview(
                    keys = activeKeys,
                    style = state.config.style,
                    labelMode = state.config.labelMode,
                    replacing = replacing,
                    motionOn = motionOn,
                    onReplace = { key -> apply(state.replace(key)) },
                )

                AnimatedVisibility(visible = replacing) {
                    if (pending != null) {
                        ReplaceBanner(
                            incoming = stringResource(pending.titleRes),
                            targets = activeKeys.mapNotNull { FloatingNavBar.tabForKey(it) },
                            onPick = { key ->
                                HapticUtils.segmentTick(view)
                                apply(state.replace(key))
                            },
                            onCancel = { cancelReplace() },
                        )
                    }
                }

                Column(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .pointerInput(replacing) {
                                // A tap on empty space leaves the "Replace which?" state.
                                if (replacing) detectTapGestures { cancelReplace() }
                            }.verticalScroll(rememberScrollState())
                            .padding(bottom = 88.dp),
                ) {
                    SheetSectionLabel(stringResource(R.string.nav_edit_labels))
                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                        ConnectedButtonGroup(
                            labels = labelEntries,
                            selectedIndex = labelValues.indexOf(state.config.labelMode),
                            enabled = true,
                            onSelect = { i -> labelValues.getOrNull(i)?.let { v -> apply(state.withLabelMode(v)) } },
                        )
                    }

                    SheetSectionLabel(stringResource(R.string.settings_floating_nav_style_title))
                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                        ConnectedButtonGroup(
                            labels = styleEntries,
                            selectedIndex = styleValues.indexOf(state.config.style),
                            enabled = true,
                            onSelect = { i -> styleValues.getOrNull(i)?.let { v -> apply(state.withStyle(v)) } },
                        )
                    }

                    SheetSectionLabel(stringResource(R.string.nav_edit_presets))
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PresetChip(
                            label = stringResource(R.string.nav_customizer_preset_center_5),
                            selected = activeKeys == FloatingNavBar.PRESET_CENTER_5,
                            onClick = { apply(state.applyPreset(FloatingNavBar.PRESET_CENTER_5)) },
                        )
                        PresetChip(
                            label = stringResource(R.string.nav_customizer_preset_center_3),
                            selected = activeKeys == FloatingNavBar.PRESET_CENTER_3,
                            onClick = { apply(state.applyPreset(FloatingNavBar.PRESET_CENTER_3)) },
                        )
                        PresetChip(
                            label = stringResource(R.string.nav_customizer_preset_default),
                            selected = activeKeys == FloatingNavBar.PRESET_DEFAULT_4,
                            onClick = { apply(state.applyPreset(FloatingNavBar.PRESET_DEFAULT_4)) },
                        )
                        PresetChip(
                            label = stringResource(R.string.nav_customizer_preset_all),
                            selected = activeKeys == FloatingNavBar.PRESET_ALL_5,
                            onClick = { apply(state.applyPreset(FloatingNavBar.PRESET_ALL_5)) },
                        )
                        PresetChip(
                            label = stringResource(R.string.nav_customizer_preset_terminal),
                            selected = activeKeys == FloatingNavBar.PRESET_TERMINAL_5,
                            onClick = { apply(state.applyPreset(FloatingNavBar.PRESET_TERMINAL_5)) },
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    SheetSectionLabel(stringResource(R.string.nav_customizer_active_tabs, activeKeys.size))

                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .animateContentSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        activeKeys.forEachIndexed { index, key ->
                            val tab = FloatingNavBar.tabForKey(key) ?: return@forEachIndexed
                            val isCenter = activeKeys.size % 2 == 1 && index == activeKeys.size / 2

                            ActiveTabItem(
                                index = index,
                                totalCount = activeKeys.size,
                                isCenter = isCenter,
                                tab = tab,
                                canRemove = state.canRemove,
                                canMoveUp = index > 0,
                                canMoveDown = index < activeKeys.size - 1,
                                onMoveUp = {
                                    HapticUtils.segmentTick(view)
                                    state = state.move(index, index - 1)
                                    write()
                                },
                                onMoveDown = {
                                    HapticUtils.segmentTick(view)
                                    state = state.move(index, index + 1)
                                    write()
                                },
                                // While dragging, rows swap locally; the bar is rebuilt once on release.
                                onDragMoveUp = {
                                    HapticUtils.segmentTick(view)
                                    state = state.move(index, index - 1)
                                },
                                onDragMoveDown = {
                                    HapticUtils.segmentTick(view)
                                    state = state.move(index, index + 1)
                                },
                                onDragEnd = { write() },
                                onRemove = {
                                    HapticUtils.tap(view)
                                    apply(state.remove(key))
                                },
                                onPick = if (replacing) ({ apply(state.replace(key)) }) else null,
                            )
                        }
                    }

                    if (availableTabs.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        SheetSectionLabel(stringResource(R.string.nav_customizer_available_tabs))

                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .animateContentSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            availableTabs.forEach { tab ->
                                AvailableTabItem(
                                    tab = tab,
                                    barFull = state.isFull,
                                    isPending = state.pendingReplace == tab.key,
                                    replaceTargets = activeKeys.mapNotNull { FloatingNavBar.tabForKey(it) },
                                    onAdd = {
                                        HapticUtils.tap(view)
                                        if (state.pendingReplace == tab.key) cancelReplace() else apply(state.add(tab.key))
                                    },
                                    onReplaceTarget = { target -> apply(state.add(tab.key).replace(target)) },
                                )
                            }
                        }
                    }
                }
            }

            // Inside the sheet, so it is never hidden behind the sheet window.
            SnackbarHost(
                hostState = snackbarHost,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    @Composable
    private fun ReplaceBanner(
        incoming: String,
        targets: List<FloatingNavBar.TabSpec>,
        onPick: (String) -> Unit,
        onCancel: () -> Unit,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.nav_edit_replace_prompt, incoming),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    targets.forEach { tab ->
                        val name = stringResource(tab.titleRes)
                        val description = stringResource(R.string.nav_edit_replace_action, name)
                        FilledTonalButton(
                            onClick = { onPick(tab.key) },
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = description },
                        ) { Text(name) }
                    }
                }
            }
        }
    }

    @Composable
    private fun PresetChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
    ) {
        AssistChip(
            onClick = onClick,
            label = {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
            },
            colors =
                AssistChipDefaults.assistChipColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    labelColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                ),
            border =
                if (selected) {
                    AssistChipDefaults.assistChipBorder(
                        enabled = true,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                    )
                } else {
                    null
                },
            shape = RoundedCornerShape(12.dp),
        )
    }

    @Composable
    private fun LiveBarPreview(
        keys: List<String>,
        style: String,
        labelMode: String,
        replacing: Boolean,
        motionOn: Boolean,
        onReplace: (String) -> Unit,
    ) {
        val previewShape =
            when (style) {
                FloatingNavBar.STYLE_DOCKED ->
                    RoundedCornerShape(
                        topStart = 20.dp,
                        topEnd = 20.dp,
                        bottomStart = 0.dp,
                        bottomEnd = 0.dp,
                    )
                FloatingNavBar.STYLE_CAPSULE -> CircleShape
                FloatingNavBar.STYLE_COMPACT -> RoundedCornerShape(18.dp)
                else -> RoundedCornerShape(26.dp)
            }

        val previewModifier =
            when (style) {
                FloatingNavBar.STYLE_DOCKED ->
                    Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                FloatingNavBar.STYLE_CAPSULE ->
                    Modifier
                        .width(300.dp)
                        .height(56.dp)
                FloatingNavBar.STYLE_COMPACT ->
                    Modifier
                        .width(260.dp)
                        .height(54.dp)
                else ->
                    Modifier
                        .fillMaxWidth(0.92f)
                        .height(60.dp)
            }

        val tabShape =
            when (style) {
                FloatingNavBar.STYLE_CAPSULE -> CircleShape
                FloatingNavBar.STYLE_COMPACT -> RoundedCornerShape(12.dp)
                else -> RoundedCornerShape(18.dp)
            }
        val iconSize = if (style == FloatingNavBar.STYLE_COMPACT) 18.dp else 20.dp
        // Tabs jiggle while the sheet waits for the one to replace; still (but tinted) with motion off.
        val wiggle = if (replacing && motionOn) rememberWiggle() else 0f
        var selectedKey by remember(keys) {
            mutableStateOf(
                if ("home" in keys) "home" else keys.firstOrNull().orEmpty(),
            )
        }

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = previewModifier,
                shape = previewShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                border =
                    androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    ),
                tonalElevation = 2.dp,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    keys.forEach { key ->
                        val tab = FloatingNavBar.tabForKey(key) ?: return@forEach
                        val isSelected = key == selectedKey
                        val showLabel =
                            when (labelMode) {
                                "labeled" -> true
                                "unlabeled" -> false
                                else -> isSelected
                            }

                        val pillWidth by animateDpAsState(
                            targetValue = if (isSelected) 48.dp else 32.dp,
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            label = "navPreviewPillWidth",
                        )
                        val pillColor by animateColorAsState(
                            targetValue =
                                when {
                                    replacing -> MaterialTheme.colorScheme.tertiaryContainer
                                    isSelected -> MaterialTheme.colorScheme.secondaryContainer
                                    else -> Color.Transparent
                                },
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "navPreviewPillColor",
                        )
                        val iconTint by animateColorAsState(
                            targetValue =
                                if (isSelected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                },
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "navPreviewIconTint",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.06f else 1f,
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            label = "navPreviewIconScale",
                        )

                        Column(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .graphicsLayer { rotationZ = if (key.hashCode() % 2 == 0) wiggle else -wiggle }
                                    .clip(RoundedCornerShape(14.dp))
                                    .then(
                                        if (replacing) {
                                            Modifier.clickable(
                                                onClickLabel = stringResource(R.string.nav_edit_replace_action, stringResource(tab.titleRes)),
                                                role = Role.Button,
                                            ) { onReplace(key) }
                                        } else {
                                            Modifier.pointerInput(key) {
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val down = awaitPointerEvent()
                                                        if (down.changes.any { it.pressed }) {
                                                            selectedKey = key
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                    ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .width(pillWidth)
                                        .height(26.dp)
                                        .clip(tabShape)
                                        .background(pillColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(tab.iconRes),
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(iconSize * iconScale),
                                )
                            }
                            if (showLabel) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(tab.titleRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color =
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                        },
                                )
                            }
                        }
                    }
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

    @Composable
    private fun ActiveTabItem(
        index: Int,
        totalCount: Int,
        isCenter: Boolean,
        tab: FloatingNavBar.TabSpec,
        canRemove: Boolean,
        canMoveUp: Boolean,
        canMoveDown: Boolean,
        onMoveUp: () -> Unit,
        onMoveDown: () -> Unit,
        onDragMoveUp: () -> Unit,
        onDragMoveDown: () -> Unit,
        onDragEnd: () -> Unit,
        onRemove: () -> Unit,
        onPick: (() -> Unit)? = null,
    ) {
        val view = LocalView.current
        var accumulatedDragY by remember { mutableFloatStateOf(0f) }
        // The drag block is keyed on the tab, so it must read the live index and callbacks.
        val liveIndex by rememberUpdatedState(index)
        val liveTotal by rememberUpdatedState(totalCount)
        val liveMoveUp by rememberUpdatedState(onDragMoveUp)
        val liveMoveDown by rememberUpdatedState(onDragMoveDown)
        val liveEnd by rememberUpdatedState(onDragEnd)

        val rowModifier = Modifier.fillMaxWidth()
        val rowShape = RoundedCornerShape(16.dp)
        val rowBorder =
            when {
                onPick != null -> androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary)
                isCenter ->
                    androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                    )
                else -> null
            }
        val rowColor = if (onPick != null) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer
        val rowContent: @Composable () -> Unit = {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Drag handle for smooth vertical drag-to-reorder
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .pointerInput(tab.key) {
                                detectDragGestures(
                                    onDragStart = {
                                        accumulatedDragY = 0f
                                        HapticUtils.gestureStart(view)
                                    },
                                    onDragEnd = {
                                        accumulatedDragY = 0f
                                        HapticUtils.gestureEnd(view)
                                        liveEnd()
                                    },
                                    onDragCancel = {
                                        accumulatedDragY = 0f
                                        liveEnd()
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        accumulatedDragY += dragAmount.y
                                        val threshold = 38.dp.toPx()
                                        if (accumulatedDragY > threshold && liveIndex < liveTotal - 1) {
                                            liveMoveDown()
                                            accumulatedDragY -= threshold
                                        } else if (accumulatedDragY < -threshold && liveIndex > 0) {
                                            liveMoveUp()
                                            accumulatedDragY += threshold
                                        }
                                    },
                                )
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_drag_handle),
                        contentDescription = stringResource(R.string.nav_customizer_cd_drag),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Index or Center badge
                Box(
                    modifier =
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCenter) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                        .copy(alpha = 0.14f)
                                        .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
                                },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (index + 1).toString(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isCenter) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Tab Icon container
                Box(
                    modifier =
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(tab.iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Title & Description
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(tab.titleRes),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (isCenter) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            ) {
                                Text(
                                    text = stringResource(R.string.nav_customizer_center_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(tab.descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Move Up
                IconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_outline_arrow_upward_24),
                        contentDescription = stringResource(R.string.nav_customizer_cd_move_up),
                        tint = if (canMoveUp) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Move Down
                IconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_outline_arrow_downward_24),
                        contentDescription = stringResource(R.string.nav_customizer_cd_move_down),
                        tint = if (canMoveDown) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Remove Tab
                IconButton(
                    onClick = onRemove,
                    enabled = canRemove,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close_24),
                        contentDescription = stringResource(R.string.nav_customizer_cd_remove),
                        tint = if (canRemove) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.error.copy(alpha = 0.25f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (onPick != null) {
            Surface(
                onClick = onPick,
                modifier = rowModifier,
                shape = rowShape,
                color = rowColor,
                border = rowBorder,
                content = rowContent,
            )
        } else {
            Surface(
                modifier = rowModifier,
                shape = rowShape,
                color = rowColor,
                border = rowBorder,
                content = rowContent,
            )
        }
    }

    @Composable
    private fun AvailableTabItem(
        tab: FloatingNavBar.TabSpec,
        barFull: Boolean,
        isPending: Boolean,
        replaceTargets: List<FloatingNavBar.TabSpec>,
        onAdd: () -> Unit,
        onReplaceTarget: (String) -> Unit,
    ) {
        val context = LocalContext.current
        // TalkBack: with a full bar, one "Replace <tab>" action per tab swaps in a single step.
        val a11yActions =
            if (barFull) {
                replaceTargets.map { target ->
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
        val addDescription =
            if (barFull) {
                stringResource(R.string.nav_edit_cd_replace_with, stringResource(tab.titleRes))
            } else {
                stringResource(R.string.nav_customizer_cd_add)
            }

        Surface(
            modifier = Modifier.fillMaxWidth().semantics { customActions = a11yActions },
            shape = RoundedCornerShape(16.dp),
            color = if (isPending) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            border = if (isPending) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary) else null,
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Grey-backed icon: this tab is off the bar.
                Box(
                    modifier =
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(tab.iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(tab.titleRes),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(tab.descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Add, or (bar full) start a replace: either way one tap, never disabled.
                IconButton(
                    onClick = onAdd,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(if (barFull) R.drawable.ic_swap_horiz_24 else R.drawable.ic_add_24),
                        contentDescription = addDescription,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "nav_customizer_sheet"

        fun show(fm: FragmentManager) {
            if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
            NavCustomizerSheet().show(fm, TAG)
        }
    }
}
