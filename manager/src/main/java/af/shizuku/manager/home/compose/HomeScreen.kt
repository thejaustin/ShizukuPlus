package af.shizuku.manager.home.compose

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.DesignMotion
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.HeaderCollapse
import af.shizuku.manager.widget.FloatingNavBar
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    isEditMode: Boolean,
    isOneHanded: Boolean,
    isOneUi: Boolean = ShizukuSettings.isOneUiThemeEnabled(),
    isServerRunning: Boolean = false,
    onStopClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onHelpClick: () -> Unit,
    onDoneClick: () -> Unit,
    onRestoreHomeCards: () -> Unit,
    recyclerViewProvider: (Context, PaddingValues) -> RecyclerView,
) {
    val configuration = LocalConfiguration.current
    val screenHeightDp = configuration.screenHeightDp.dp
    val context = LocalContext.current
    val appDisplayName = remember(context) { ShizukuSettings.getCustomAppName(context) }
    val isDropIn = remember(context) { EnvironmentUtils.isDropIn(context) }
    val animationsEnabled = ShizukuSettings.isExpressiveAnimationsEnabled()
    // Header motion runs on the theme's MotionScheme springs; 0 animation scale (Expressive
    // animations or system animations off) snaps.
    val motionOn = ShizukuSettings.scaledAnimationDuration(200) > 0
    val motionScheme = MaterialTheme.motionScheme

    // Status bar height — must be included in the Surface height so content sits below it,
    // not behind it. The inner Box gets windowInsetsPadding(statusBars) to push all content
    // (icons, title) below the status bar without shrinking the available content area.
    // Use safeDrawing (= systemBars ∪ displayCutout) so OEMs like Xiaomi HyperOS that report
    // statusBars as 0 still give us the correct top offset and the icons remain clickable.
    val statusBarPadding = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

    // When one-handed or One UI: expanded viewing area occupies ~38% of screen height (or the
    // Appearance height setting while design themes are on; One UI's own is 36%), letting the
    // thumb reach the interaction zone below. Otherwise stay at a flat 64dp bar.
    val expandedHeight =
        if (isOneHanded || isOneUi) {
            (
                screenHeightDp *
                    af.shizuku.manager.ShizukuSettings
                        .getOneHandedHeaderFraction()
            ).coerceIn(
                240.dp,
                if (af.shizuku.manager.ShizukuSettings
                        .isExperimentalDesignThemesEnabled()
                ) {
                    420.dp
                } else {
                    360.dp
                },
            )
        } else {
            64.dp
        }
    val collapsedHeight = 64.dp
    val designTitle = (isOneHanded || isOneUi) && ShizukuSettings.isExperimentalDesignThemesEnabled()

    val density = LocalDensity.current
    // Include status bar in the px values so the offset limit is calculated against the full
    // on-screen bar height (content + status bar), keeping collapse math correct.
    val expandedHeightPx = with(density) { (expandedHeight + statusBarPadding).toPx() }
    val collapsedHeightPx = with(density) { (collapsedHeight + statusBarPadding).toPx() }
    val heightOffsetLimit = -(expandedHeightPx - collapsedHeightPx)

    val topAppBarState = rememberTopAppBarState()
    // Override the limit each frame so the custom expanded height drives collapse instead of
    // LargeTopAppBar's fixed internal size.
    SideEffect {
        if (topAppBarState.heightOffsetLimit != heightOffsetLimit) {
            topAppBarState.heightOffsetLimit = heightOffsetLimit
            // Re-coerce the existing offset to the new limit via the setter.
            // heightOffset's getter returns the raw stored float without coercion; only the
            // setter enforces [heightOffsetLimit, 0f]. Without this reassignment, switching
            // from one-handed (large bar) to flat mode while scrolled down leaves heightOffset
            // far below the new limit, making the next Compose frame produce a negative Surface
            // height that throws "Padding must be non-negative".
            topAppBarState.heightOffset = topAppBarState.heightOffset
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    // Snap fully open or fully closed when the user lifts their finger.
    val isScrollIdle = remember { mutableStateOf(true) }
    // Design themes: the list the header sits over, and a flag that stops our own glue scrolling
    // from being counted as the user's scroll.
    val homeRv = remember { mutableStateOf<RecyclerView?>(null) }
    val gluing = remember { booleanArrayOf(false) }
    val designTitleNow by rememberUpdatedState(designTitle)
    LaunchedEffect(isScrollIdle.value) {
        if (isScrollIdle.value) {
            val state = scrollBehavior.state
            val rv = homeRv.value
            // Design themes: the list rests at its top, so its first item sits a full expanded
            // header down. The header must be fully open then, or an empty gap shows under it.
            // Design themes: the header may never be more collapsed than the list allows. The
            // list's first item sits a full expanded header down at scroll offset 0, so a list
            // scrolled back to offset N needs the header open by at least N, or a gap shows.
            if (designTitle && rv != null) {
                val minOffset = maxOf(state.heightOffsetLimit, -rv.computeVerticalScrollOffset().toFloat())
                if (state.heightOffset < minOffset) {
                    hdrDbg("INVARIANT-OPEN to=$minOffset", state, rv)
                    if (ShizukuSettings.scaledAnimationDuration(200) <= 0) {
                        state.heightOffset = minOffset
                    } else {
                        val sp = DesignMotion.headerSnap(ShizukuSettings.getOneHandedDesignTheme())
                        snapHeader(state, minOffset, null, gluing, spring(dampingRatio = sp.damping, stiffness = sp.stiffness))
                    }
                }
            }
            val fraction = state.collapsedFraction
            val atTop = designTitle && rv != null && !rv.canScrollVertically(-1)
            hdrDbg("IDLE-EFFECT designTitle=$designTitle atTop=$atTop rvNull=${rv == null}", state, rv)
            if (atTop && state.heightOffset != 0f) {
                hdrDbg("FORCE-OPEN(idle, at top)", state, rv)
                if (ShizukuSettings.scaledAnimationDuration(200) <= 0) {
                    state.heightOffset = 0f
                } else {
                    val s = DesignMotion.headerSnap(ShizukuSettings.getOneHandedDesignTheme())
                    snapHeader(state, 0f, rv, gluing, spring(dampingRatio = s.damping, stiffness = s.stiffness))
                }
            } else if (fraction > 0.001f && fraction < 0.999f) {
                val target = if (fraction >= 0.5f) state.heightOffsetLimit else 0f
                hdrDbg("SNAP target=$target", state, rv)
                // Design themes on: the One-handed motion setting picks the snap (read here so a
                // change in Appearance applies without recreating Home), and no motion snaps
                // straight there. Off: the original spring, unchanged.
                if (ShizukuSettings.isExperimentalDesignThemesEnabled()) {
                    if (ShizukuSettings.scaledAnimationDuration(200) <= 0) {
                        state.heightOffset = target
                    } else {
                        val s = DesignMotion.headerSnap(ShizukuSettings.getOneHandedDesignTheme())
                        snapHeader(state, target, if (designTitle) rv else null, gluing, spring(dampingRatio = s.damping, stiffness = s.stiffness))
                    }
                } else {
                    Animatable(state.heightOffset).animateTo(
                        target,
                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                    ) { state.heightOffset = value }
                }
            }
        }
    }

    // In flat (non-one-handed, non-OneUI) mode treat the bar as always collapsed so the
    // title never partially animates.
    val fraction = if (isOneHanded || isOneUi) scrollBehavior.state.collapsedFraction else 1f
    val curvedFraction = FastOutSlowInEasing.transform(fraction)

    val isDarkTheme = androidx.compose.foundation.isSystemInDarkTheme()
    val isBlackTheme =
        isDarkTheme &&
            af.shizuku.manager.app.ThemeHelper
                .isBlackNightTheme(context)
    val isOled =
        (isBlackTheme || ShizukuSettings.isAmoledPlusEnabled()) &&
            (isDarkTheme || ((context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES))
    val homePageBackground = if (isOled) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.surface
    val homeBarScrolledColor = if (isOled) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.surfaceContainer

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Surface(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(
                            (expandedHeight + statusBarPadding + with(density) { scrollBehavior.state.heightOffset.toDp() })
                                .coerceAtLeast(collapsedHeight + statusBarPadding),
                        ),
                color =
                    androidx.compose.ui.graphics
                        .lerp(homePageBackground, homeBarScrolledColor, curvedFraction),
                // Same reason as the settings header: an interpolated colour matches no
                // colorScheme token, so contentColorFor() gives Unspecified and the title falls
                // back to black mid-collapse. AMOLED is affected at rest as well, since the
                // background is Color.Black there.
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                // Use pre-computed statusBarPadding (captured before the Scaffold) rather than
                // windowInsetsPadding(WindowInsets.statusBars) inside the topBar slot. Scaffold
                // in Material3 1.4+ consumes contentWindowInsets before composing its slots, so
                // WindowInsets.statusBars inside the topBar returns 0, hiding the action buttons
                // behind the status bar on Android 17+ (#528).
                val layoutDirection = LocalLayoutDirection.current
                val safeHorizontalInsets = WindowInsets.safeDrawing.asPaddingValues()
                val startPaddingInset = safeHorizontalInsets.calculateStartPadding(layoutDirection)
                val endPaddingInset = safeHorizontalInsets.calculateEndPadding(layoutDirection)
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(
                                top = statusBarPadding,
                                start = startPaddingInset,
                                end = endPaddingInset,
                            ),
                ) {
                    // Action icons pinned at top-end inside the 64dp collapsed row

                    AnimatedContent(
                        targetState = isEditMode,
                        transitionSpec = {
                            val enter =
                                if (motionOn) {
                                    fadeIn(motionScheme.fastEffectsSpec())
                                } else {
                                    EnterTransition.None
                                }
                            val exit =
                                if (motionOn) {
                                    fadeOut(motionScheme.fastEffectsSpec())
                                } else {
                                    ExitTransition.None
                                }
                            (enter togetherWith exit) using
                                SizeTransform(
                                    clip = false,
                                    sizeAnimationSpec = { _, _ -> if (motionOn) motionScheme.defaultSpatialSpec() else snap() },
                                )
                        },
                        contentAlignment = Alignment.CenterEnd,
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                // No backdrop: a transparent->surface gradient drew a grey block on
                                // black/AMOLED pages, and the title already reserves end padding.
                                .height(collapsedHeight),
                        label = "topBarActions",
                    ) { editMode ->
                        val localView = LocalView.current
                        Row(
                            modifier = Modifier.padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (editMode) {
                                IconButton(onClick = {
                                    HapticUtils.tap(localView)
                                    onRestoreHomeCards()
                                }) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_restore_24),
                                        contentDescription = stringResource(id = R.string.home_restore_default),
                                    )
                                }
                                TextButton(onClick = {
                                    HapticUtils.success(localView)
                                    onDoneClick()
                                }) {
                                    Text(
                                        text = stringResource(R.string.home_edit_mode_done),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                // Stop is an X here only if the user opted in (Experimental);
                                // otherwise it lives on the status card icon.
                                var stopInTopBar by remember { mutableStateOf(ShizukuSettings.isStopInTopBarEnabled()) }
                                DisposableEffect(context) {
                                    val prefs = ShizukuSettings.getPreferences()
                                    val listener =
                                        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                                            if (key == ShizukuSettings.Keys.KEY_STOP_IN_TOP_BAR) {
                                                stopInTopBar = ShizukuSettings.isStopInTopBarEnabled()
                                            }
                                        }
                                    prefs.registerOnSharedPreferenceChangeListener(listener)
                                    onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
                                }
                                // Stop only when running; Help when stopped (and always when the X is off).
                                if (stopInTopBar && isServerRunning) {
                                    IconButton(onClick = {
                                        HapticUtils.tap(localView)
                                        onStopClick()
                                    }) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_close_24),
                                            contentDescription = stringResource(id = R.string.action_stop),
                                        )
                                    }
                                } else {
                                    IconButton(onClick = {
                                        HapticUtils.tap(localView)
                                        onHelpClick()
                                    }) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_help_outline_24),
                                            contentDescription = stringResource(id = R.string.settings_plus_learn_more),
                                        )
                                    }
                                }
                                var hasSettingsInNavBar by remember {
                                    mutableStateOf(
                                        ShizukuSettings.isHideTopSettingsWithNavbarEnabled() &&
                                            FloatingNavBar.isEnabled() &&
                                            FloatingNavBar.getActiveTabs().any { it.key == "settings" },
                                    )
                                }
                                DisposableEffect(context) {
                                    val prefs = ShizukuSettings.getPreferences()
                                    val listener =
                                        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                                            if (key == FloatingNavBar.KEY_ENABLED ||
                                                key == FloatingNavBar.KEY_TAB_ORDER ||
                                                key == FloatingNavBar.KEY_TABS ||
                                                key == ShizukuSettings.Keys.KEY_HIDE_TOP_SETTINGS_WITH_NAVBAR
                                            ) {
                                                hasSettingsInNavBar =
                                                    ShizukuSettings.isHideTopSettingsWithNavbarEnabled() &&
                                                    FloatingNavBar.isEnabled() &&
                                                    FloatingNavBar.getActiveTabs().any { it.key == "settings" }
                                            }
                                        }
                                    prefs.registerOnSharedPreferenceChangeListener(listener)
                                    onDispose {
                                        prefs.unregisterOnSharedPreferenceChangeListener(listener)
                                    }
                                }
                                if (!hasSettingsInNavBar) {
                                    IconButton(onClick = {
                                        HapticUtils.tap(localView)
                                        onSettingsClick()
                                    }) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_settings_outline_24),
                                            contentDescription = stringResource(id = R.string.settings_title),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Title: slides from center (expanded) → start (collapsed) via BiasAlignment.
                    // horizontalBias: 0 = center, -1 = start.
                    val horizontalBias = -curvedFraction
                    val startPadding = lerp(start = 24.dp, stop = 16.dp, fraction = curvedFraction)
                    val endPaddingStop by animateDpAsState(
                        targetValue = if (isEditMode) 120.dp else 96.dp,
                        animationSpec = if (motionOn) motionScheme.defaultSpatialSpec() else snap(),
                        label = "titleEndPaddingStop",
                    )
                    val endPadding = lerp(start = 24.dp, stop = endPaddingStop, fraction = curvedFraction)
                    // Design themes: One UI-style big title. The big title keeps its expanded layout and
                    // only fades and drifts (graphicsLayer, no relayout); a separate small title fades
                    // in at the end. Gate off keeps the morphing title below.
                    if (designTitle) {
                        val expandedPx = with(density) { expandedHeight.toPx() }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .layout { measurable, c ->
                                        val p = measurable.measure(Constraints.fixed(c.maxWidth, expandedPx.toInt()))
                                        layout(c.maxWidth, c.maxHeight) { p.place(0, 0) }
                                    }.graphicsLayer {
                                        val state = scrollBehavior.state
                                        alpha = HeaderCollapse.bigTitleAlpha(state.collapsedFraction)
                                        translationY = HeaderCollapse.bigTitleTranslationY(state.heightOffset, !motionOn)
                                    }.padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        top = if (isOneUi) 32.dp else 24.dp,
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            HomeHeaderTitle(0f, isOneUi, isEditMode, isDropIn, appDisplayName, motionOn)
                        }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(collapsedHeight)
                                    .graphicsLayer { alpha = HeaderCollapse.smallTitleAlpha(scrollBehavior.state.collapsedFraction) }
                                    .padding(start = 16.dp, end = endPaddingStop),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            HomeHeaderTitle(1f, isOneUi, isEditMode, isDropIn, appDisplayName, motionOn)
                        }
                    } else {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(
                                        start = startPadding,
                                        end = endPadding,
                                        top = lerp(start = if (isOneUi) 32.dp else 24.dp, stop = 0.dp, fraction = curvedFraction),
                                    ),
                            contentAlignment = BiasAlignment(horizontalBias, 0f),
                        ) {
                            HomeHeaderTitle(curvedFraction, isOneUi, isEditMode, isDropIn, appDisplayName, motionOn)
                        }
                    }

                    // Hairline divider fades in as the bar collapses
                    if (curvedFraction > 0.4f) {
                        val dividerAlpha = ((curvedFraction - 0.4f) / 0.6f).coerceIn(0f, 1f)
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(0.8.dp)
                                    .graphicsLayer { alpha = dividerAlpha }
                                    .background(
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                    ),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        // innerPadding.top decreases as the bar collapses during scroll. Using it directly
        // causes recyclerViewProvider to call setPadding with shrinking values every frame,
        // which fights the RecyclerView's own scroll and pulls content upward mid-scroll.
        // Fix: track the maximum top seen — that's the fully-expanded bar height + insets,
        // which is the correct permanent RecyclerView top padding. It only rises (never drops
        // during scroll), so the RecyclerView padding is stable once the bar is first rendered.
        val stableTop = remember(expandedHeight) { mutableStateOf(0.dp) }
        SideEffect {
            val t = innerPadding.calculateTopPadding()
            if (t > stableTop.value) stableTop.value = t
            if (af.shizuku.manager.BuildConfig.DEBUG) {
                android.util.Log.d("HdrDbg", "PADDING innerTop=$t stableTop=${stableTop.value} expandedHeight=$expandedHeight status=$statusBarPadding collapsed=$collapsedHeight limitPx=${scrollBehavior.state.heightOffsetLimit}")
            }
        }
        val navClearance =
            if (ShizukuSettings.isFloatingNavBarEnabled()) {
                160.dp
            } else {
                72.dp
            }
        val adjustedPadding =
            PaddingValues(
                top = stableTop.value,
                bottom = innerPadding.calculateBottomPadding() + navClearance,
            )
        AnimatedGradientBackground(pureBlack = isOled) {
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { context ->
                        recyclerViewProvider(context, adjustedPadding).also { rv ->
                            homeRv.value = rv
                            (rv.parent as? android.view.ViewGroup)?.removeView(rv)
                            (rv.getTag(R.id.tag_home_scroll_listener) as? RecyclerView.OnScrollListener)?.let { oldListener ->
                                rv.removeOnScrollListener(oldListener)
                            }
                            val newListener =
                                object : RecyclerView.OnScrollListener() {
                                    override fun onScrolled(
                                        recyclerView: RecyclerView,
                                        dx: Int,
                                        dy: Int,
                                    ) {
                                        val state = scrollBehavior.state
                                        val limit = state.heightOffsetLimit
                                        hdrDbg("onScrolled dy=$dy glue=${gluing[0]}", state, recyclerView)
                                        if (gluing[0]) return
                                        when {
                                            // Design themes: the list is back at its top, so the
                                            // header is fully open whatever else was counted.
                                            // (see the idle effect for the invariant)
                                            designTitleNow && !recyclerView.canScrollVertically(-1) ->
                                                state.heightOffset = 0f
                                            dy > 0 ->
                                                state.heightOffset =
                                                    (state.heightOffset - dy).coerceAtLeast(limit)
                                            dy < 0 && !recyclerView.canScrollVertically(-1) ->
                                                state.heightOffset =
                                                    (state.heightOffset - dy).coerceAtMost(0f)
                                        }
                                        if (designTitleNow) {
                                            val floor = maxOf(limit, -recyclerView.computeVerticalScrollOffset().toFloat())
                                            if (state.heightOffset < floor) state.heightOffset = floor
                                        }
                                        state.contentOffset -= dy
                                    }

                                    override fun onScrollStateChanged(
                                        recyclerView: RecyclerView,
                                        newState: Int,
                                    ) {
                                        isScrollIdle.value = (newState == RecyclerView.SCROLL_STATE_IDLE)
                                        hdrDbg("scrollState=$newState", scrollBehavior.state, recyclerView)
                                    }
                                }
                            rv.addOnScrollListener(newListener)
                            rv.setTag(R.id.tag_home_scroll_listener, newListener)
                        }
                    },
                    update = { view -> recyclerViewProvider(view.context, adjustedPadding) },
                    onRelease = { rv ->
                        (rv.getTag(R.id.tag_home_scroll_listener) as? RecyclerView.OnScrollListener)?.let {
                            rv.removeOnScrollListener(it)
                            rv.setTag(R.id.tag_home_scroll_listener, null)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
fun AnimatedGradientBackground(
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    // AMOLED / AMOLED+: the tint (3-8% primary/tertiary/secondary) is what kept the home page
    // from being true black. Keep it pure black there, no animation running.
    if (pureBlack) {
        Box(modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
            content()
        }
        return
    }
    val animationsEnabled = ShizukuSettings.isExpressiveAnimationsEnabled()
    val infiniteTransition = rememberInfiniteTransition(label = "gradientTransition")
    val alphaAnim =
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = if (animationsEnabled) 1f else 0f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(15000, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "gradientAlpha",
        )

    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val a = alphaAnim.value
                    val c1 = primaryColor.copy(alpha = 0.03f + 0.05f * a)
                    val c2 = tertiaryColor.copy(alpha = 0.03f + 0.05f * (1f - a))
                    val c3 = secondaryColor.copy(alpha = 0.03f)

                    drawRect(
                        brush =
                            Brush.sweepGradient(
                                colors = listOf(c1, c2, c3, c1),
                                center = Offset(size.width, size.height),
                            ),
                    )
                },
    ) {
        content()
    }
}

/**
 * Animates the header to [target]. With a [rv], the list is scrolled by the same distance so its
 * content stays glued under the header instead of leaving a gap (Design themes only).
 */
private suspend fun snapHeader(
    state: androidx.compose.material3.TopAppBarState,
    target: Float,
    rv: RecyclerView?,
    gluing: BooleanArray,
    spec: androidx.compose.animation.core.AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 380f),
) {
    var last = state.heightOffset
    Animatable(last).animateTo(target, spec) {
        state.heightOffset = value
        val d = value - last
        last = value
        if (rv != null && d != 0f) {
            gluing[0] = true
            try {
                rv.scrollBy(0, (-d).roundToInt())
            } finally {
                gluing[0] = false
            }
        }
    }
}

/**
 * The home header's title (and Drop-in badge) at [frac] of the collapse: 0 is the big expanded
 * title, 1 the small toolbar title. Shared by the morphing title and, with Design themes on, by the
 * separate big and small titles.
 */
@Composable
private fun HomeHeaderTitle(
    frac: Float,
    isOneUi: Boolean,
    isEditMode: Boolean,
    isDropIn: Boolean,
    appDisplayName: String,
    motionOn: Boolean,
) {
    val motionScheme = MaterialTheme.motionScheme
    val isBoldTypography = ShizukuSettings.isBoldTypographyEnabled()
    val titleFontSize =
        lerp(
            start = if (isOneUi) 36.sp else 32.sp,
            stop = 22.sp,
            fraction = frac,
        )
    val titleFontWeight =
        if (isOneUi) {
            if (frac > 0.65f) {
                if (isBoldTypography) FontWeight.ExtraBold else FontWeight.Bold
            } else {
                if (isBoldTypography) FontWeight.Black else FontWeight.ExtraBold
            }
        } else {
            if (frac > 0.65f) {
                if (isBoldTypography) FontWeight.Bold else FontWeight.SemiBold
            } else {
                if (isBoldTypography) FontWeight.ExtraBold else FontWeight.Medium
            }
        }
    val titleLetterSpacing =
        if (isOneUi) {
            lerp((-0.6).sp, (-0.2).sp, frac)
        } else {
            lerp((-0.2).sp, 0.sp, frac)
        }

    Column(
        horizontalAlignment = if (frac > 0.5f) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        Crossfade(
            targetState = isEditMode,
            animationSpec = if (motionOn) motionScheme.defaultEffectsSpec() else snap(),
            label = "titleContent",
        ) { editMode ->
            if (editMode) {
                Text(
                    text = stringResource(R.string.home_edit_mode_title),
                    style =
                        MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = titleFontWeight,
                            fontSize = titleFontSize,
                            letterSpacing = titleLetterSpacing,
                        ),
                    textAlign = if (frac > 0.5f) TextAlign.Start else TextAlign.Center,
                    maxLines = if (frac > 0.65f) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (isDropIn) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (frac > 0.5f) Arrangement.Start else Arrangement.Center,
                ) {
                    Text(
                        text = if (appDisplayName != stringResource(R.string.app_name)) appDisplayName else stringResource(R.string.brand_shizuku_plus),
                        modifier = Modifier.weight(1f, fill = false),
                        style =
                            MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = titleFontWeight,
                                fontSize = titleFontSize,
                                letterSpacing = titleLetterSpacing,
                            ),
                        textAlign = if (frac > 0.5f) TextAlign.Start else TextAlign.Center,
                        maxLines = if (frac > 0.65f) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.width(lerp(8.dp, 6.dp, frac)))
                    Surface(
                        shape = RoundedCornerShape(100),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        tonalElevation = 1.dp,
                    ) {
                        Text(
                            text = stringResource(R.string.brand_drop_in),
                            style =
                                MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.4.sp,
                                    fontSize = 11.sp,
                                ),
                            modifier =
                                Modifier.padding(
                                    horizontal = lerp(8.dp, 6.dp, frac),
                                    vertical = lerp(3.dp, 2.dp, frac),
                                ),
                            maxLines = 1,
                        )
                    }
                }
            } else {
                Text(
                    text = appDisplayName,
                    style =
                        MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = titleFontWeight,
                            fontSize = titleFontSize,
                            letterSpacing = titleLetterSpacing,
                        ),
                    textAlign = if (frac > 0.5f) TextAlign.Start else TextAlign.Center,
                    maxLines = if (frac > 0.65f) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } // end Crossfade

        // No status subtitle here: the server status card directly below already says
        // whether Shizuku is running, so the header repeated it word for word.
    }
}

// TEMP DEBUG (not for commit)
internal fun hdrDbg(
    reason: String,
    state: androidx.compose.material3.TopAppBarState,
    rv: RecyclerView?,
) {
    if (!af.shizuku.manager.BuildConfig.DEBUG) return
    val lm = rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
    val first = lm?.findFirstVisibleItemPosition()
    val firstView = first?.let { lm.findViewByPosition(it) }
    android.util.Log.d(
        "HdrDbg",
        "$reason offset=${state.heightOffset} limit=${state.heightOffsetLimit} frac=${state.collapsedFraction} " +
            "firstIdx=$first firstTop=${firstView?.top} rvPadTop=${rv?.paddingTop} clip=${rv?.clipToPadding} " +
            "scrollOffset=${rv?.computeVerticalScrollOffset()} canBack=${rv?.canScrollVertically(-1)} " +
            "scrollState=${rv?.scrollState} rvTop=${rv?.top} items=${rv?.adapter?.itemCount} " +
            "prefHeightRaw=${ShizukuSettings.getPreferences()?.getString("one_handed_header_height", null)} " +
            "headerFraction=${ShizukuSettings.getOneHandedHeaderFraction()} motionRaw=${ShizukuSettings.getPreferences()?.getString("one_handed_motion", null)} " +
            "ohTheme=${ShizukuSettings.getOneHandedDesignTheme()} gate=${ShizukuSettings.isExperimentalDesignThemesEnabled()} " +
            "animScale=${ShizukuSettings.scaledAnimationDuration(200)}",
    )
}
