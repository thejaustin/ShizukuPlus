package af.shizuku.manager.home

import af.shizuku.core.ui.AppActivity
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbPairingService
import af.shizuku.manager.app.SnackbarHelper
import af.shizuku.manager.home.compose.HomeScreen
import af.shizuku.manager.ktx.startWithSceneTransition
import af.shizuku.manager.ktx.toHtml
import af.shizuku.manager.management.AppsViewModel
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.settings.SettingsActivity
import af.shizuku.manager.update.UpdateChecker
import af.shizuku.manager.update.UpdateDialogHelper
import af.shizuku.manager.update.UpdateManager
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.MotionUtils.springTo
import af.shizuku.manager.utils.SettingsHelper
import af.shizuku.manager.utils.SettingsPage
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.UserStopFlag
import af.shizuku.manager.worker.AdbStartWorker
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.view.View
import android.widget.TextView
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.airbnb.mvrx.MavericksView
import com.airbnb.mvrx.Success
import com.airbnb.mvrx.viewModel
import com.airbnb.mvrx.withState
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.noties.markwon.Markwon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.core.ktx.unsafeLazy
import rikka.lifecycle.Status
import rikka.recyclerview.fixEdgeEffect
import rikka.shizuku.Shizuku
import timber.log.Timber
import kotlin.math.roundToInt
import com.google.android.material.R as MaterialR

open class HomeActivity :
    AppActivity(),
    MavericksView {
    private val homeModel: HomeViewModel by viewModel()
    private val appsModel: AppsViewModel by viewModels()
    private val adapter by unsafeLazy { HomeAdapter(homeModel, appsModel, lifecycleScope) }
    private var activeUpdateManager: UpdateManager? = null

    // Registered unconditionally (required before onStart); only invoked on API 33+. The
    // shell-consent notification (#377) silently no-ops without this permission, reproducing
    // the original BAL timeout with no visible cause - request it once here so every user gets
    // asked regardless of which flow (root/ADB/PC) they use to start the service.
    private val notifPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) {
            // Nothing to do either way: system handles permanently-denied dialog suppression.
        }

    // Removed getLayoutId

    // Show the "restart after update" prompt at most once per Activity instance so it doesn't
    // reappear on every state refresh while the user hasn't restarted yet.
    private var versionSkewSnackbarShown = false

    // Same once-per-session guard for the Samsung Auto Blocker hint snackbar.
    private var autoBlockerSnackbarShown = false

    // Tracks the service's running state across successive serviceStatus updates so the
    // "just started" celebratory animation below can detect a real transition. Must be a plain
    // field, not read back from homeModel's state inside the same onEach callback that just
    // committed the new status — by then withState() would already see the *new* value, not
    // the one before this particular update. Null until the first Success is observed, so the
    // animation doesn't fire on cold start just because the service happened to already be running.
    private var wasServiceRunning: Boolean? = null

    // Guard: attempt auto-restart at most once per Activity instance. Prevents re-trying on
    // every subsequent resume/status-refresh if the first attempt doesn't produce a running binder
    // quickly enough (which would create a WorkManager queue pile-up).
    private var autoRestartAttempted = false
    private var restoreNeighbours: () -> Unit = {}

    // Held so onDestroy can remove it from the static HomeEditMode (LeakCanary: the listener kept
    // every destroyed Home alive).
    private var editModeListener: (() -> Unit)? = null

    // Compose state at class level so onResume() and appearanceChangeListener can update it
    // without being in onCreate()'s closure scope.
    private var isOneHanded by mutableStateOf(ShizukuSettings.isOneHandedModeEnabled())
    private var isOneUi by mutableStateOf(ShizukuSettings.isOneUiThemeEnabled())
    private var isRoundedEdges by mutableStateOf(ShizukuSettings.isRoundedEdgesEnabled())
    private var isAmoledPlus by mutableStateOf(ShizukuSettings.isAmoledPlusEnabled())
    private var isServerRunning by mutableStateOf(ShizukuStateMachine.isRunning())

    // Strong reference required — SharedPreferences holds listeners weakly, so an inline lambda
    // would be eligible for GC immediately after registerOnSharedPreferenceChangeListener returns.
    private val appearanceChangeListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                ShizukuSettings.Keys.KEY_ICON_STYLE,
                ShizukuSettings.Keys.KEY_ICON_COLOR_MODE,
                ShizukuSettings.Keys.KEY_SHAPE_STYLE,
                ShizukuSettings.Keys.KEY_ROUNDED_EDGES,
                ShizukuSettings.Keys.KEY_EXPRESSIVE_SHAPES,
                ShizukuSettings.Keys.KEY_CORNER_ROUNDING_OVERRIDE,
                -> {
                    isRoundedEdges = ShizukuSettings.isRoundedEdgesEnabled()
                    adapter.notifyDataSetChanged()
                }
                ShizukuSettings.Keys.KEY_SHOW_TERMINAL_HOME,
                ShizukuSettings.Keys.KEY_SHOW_AUTOMATION_HOME,
                ShizukuSettings.Keys.KEY_SHOW_LEARN_MORE_HOME,
                ShizukuSettings.Keys.KEY_SHOW_ACTIVITY_LOG_HOME,
                ShizukuSettings.Keys.KEY_SHOW_START_ADB_HOME,
                ShizukuSettings.Keys.KEY_SHOW_BACKUP_HOME,
                ShizukuSettings.Keys.KEY_DEVICE_CONTROL_HOME_ENABLED,
                -> adapter.updateData()
                ShizukuSettings.Keys.KEY_ONE_HANDED_MODE,
                ShizukuSettings.Keys.KEY_ONEUI_THEME,
                -> {
                    isOneHanded = ShizukuSettings.isOneHandedModeEnabled()
                    isOneUi = ShizukuSettings.isOneUiThemeEnabled()
                }
                ShizukuSettings.Keys.KEY_AMOLED_PLUS -> {
                    isAmoledPlus = ShizukuSettings.isAmoledPlusEnabled()
                }
            }
        }

    private var wasServerRunningOnStart: Boolean? = null

    private val rejectsManagerCallback: () -> Unit = { if (!isFinishing && !isDestroyed) maybeShowVersionSkewSnackbar() }

    private val stateListener: (ShizukuStateMachine.State) -> Unit = { state ->
        val wasRunning = isServerRunning
        isServerRunning = ShizukuStateMachine.isRunning()
        when (state) {
            ShizukuStateMachine.State.RUNNING -> {
                // Shizuku started - refresh everything
                checkServerStatus()
                appsModel.load()
                ShizukuSettings.syncAllPlusFeaturesToServer()
                maybeShowVersionSkewSnackbar()
                val isColdStartRegistration = (wasServerRunningOnStart == null)
                if (isColdStartRegistration) {
                    wasServerRunningOnStart = true
                }
                // Only recommend TCP mode on an actual transition from non-running -> running,
                // never when the user simply launches the app with Shizuku already running.
                if (!isColdStartRegistration && !wasRunning) {
                    window.decorView.post {
                        if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                            val uid = runCatching { rikka.shizuku.Shizuku.getUid() }.getOrDefault(-1)
                            if (uid == 2000 && !ShizukuSettings.getTcpMode()) {
                                if (af.shizuku.manager.utils.EnvironmentUtils
                                        .isUsbConnected(this)
                                ) {
                                    af.shizuku.manager.utils.AdaptiveRecommendationManager
                                        .maybeRecommendUsbTcpMode(this)
                                } else {
                                    af.shizuku.manager.utils.AdaptiveRecommendationManager
                                        .maybeRecommendTcpMode(this)
                                }
                            }
                        }
                    }
                }
            }
            ShizukuStateMachine.State.STOPPED,
            ShizukuStateMachine.State.CRASHED,
            -> {
                if (wasServerRunningOnStart == null) {
                    wasServerRunningOnStart = false
                }
                // Shizuku stopped or crashed - refresh status display
                checkServerStatus()
                if (state == ShizukuStateMachine.State.CRASHED &&
                    af.shizuku.manager.utils.DeactivationAdvisor
                        .getRecentDropCount() >= 2
                ) {
                    window.decorView.post {
                        if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                            af.shizuku.manager.utils.DeactivationAdvisor.showStabilityTipsDialog(
                                this,
                                isAutomaticPrompt = true,
                            ) {
                                adapter.notifyDataSetChanged()
                            }
                        }
                    }
                }
            }
            else -> {
                // Starting or stopping - optional refresh
                checkServerStatus()
            }
        }
    }

    /**
     * When the running privileged server predates the currently-installed app build (the app was
     * updated but the separate server process still runs old code), surface a prompt to restart the
     * service — stale servers can silently break connections for third-party apps until restarted.
     */
    private fun showAutoBlockerSnackbar() {
        SnackbarHelper.show(
            this,
            findViewById(android.R.id.content) ?: window.decorView,
            msg = getString(R.string.snackbar_samsung_auto_blocker),
            duration = Snackbar.LENGTH_LONG,
            actionText = getString(R.string.snackbar_action_check),
            action = {
                SettingsPage.Samsung.AutoBlocker.launch(this)
            },
        )
    }

    /**
     * Stops the old server, then starts one on the current build as soon as it is gone. The stop
     * is not the user's, so it clears the stop flag the Watchdog honours, and a start that never
     * comes (the server ignoring exit()) just leaves the Restart choice to the next launch.
     */
    private fun restartStaleServer() {
        // Nothing to replace: the server is already stopping or stopped (a Restart tapped late, a
        // Stop the user just pressed), or it is no longer old. stop() would return without ending
        // anything and a listener left behind would later undo that Stop and force a start.
        if (!ShizukuStateMachine.isRunning() || !ShizukuStateMachine.isServerVersionSkewed()) return
        val app = applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        lateinit var listener: (ShizukuStateMachine.State) -> Unit
        val giveUp = Runnable { ShizukuStateMachine.removeListener(listener) }
        listener = { state ->
            if (state == ShizukuStateMachine.State.STOPPED || state == ShizukuStateMachine.State.CRASHED) {
                main.removeCallbacks(giveUp)
                ShizukuStateMachine.removeListener(listener)
                UserStopFlag.clear()
                ShizukuReceiverStarter.start(app, true)
            }
        }
        ShizukuStateMachine.addListener(listener)
        // A server that never reaches STOPPED must not leave the listener to act on a later stop.
        main.postDelayed(giveUp, RESTART_WAIT_MS)
        ShizukuReceiverStarter.stop()
    }

    private fun maybeShowVersionSkewSnackbar() {
        if (versionSkewSnackbarShown) return
        if (!ShizukuStateMachine.isServerVersionSkewed()) return
        versionSkewSnackbarShown = true
        if (ShizukuStateMachine.serverRejectsManager) {
            // A server that doesn't accept this app as its manager refuses exit() too, so there's
            // nothing to offer here beyond telling the user where it came from.
            SnackbarHelper.show(
                this,
                findViewById(android.R.id.content) ?: window.decorView,
                msg = getString(R.string.snackbar_server_foreign),
                duration = Snackbar.LENGTH_INDEFINITE,
                actionText = getString(android.R.string.ok),
                action = {},
            )
            return
        }
        if (ShizukuSettings.isAutoRestartAfterUpdateEnabled()) {
            restartStaleServer()
            SnackbarHelper.show(
                this,
                findViewById(android.R.id.content) ?: window.decorView,
                msg = getString(R.string.snackbar_server_restarting),
                duration = Snackbar.LENGTH_LONG,
                actionText = getString(android.R.string.ok),
                action = {},
            )
            return
        }
        SnackbarHelper.show(
            this,
            findViewById(android.R.id.content) ?: window.decorView,
            msg = getString(R.string.snackbar_server_version_skew),
            duration = Snackbar.LENGTH_INDEFINITE,
            actionText = getString(R.string.snackbar_action_restart),
            action = {
                // Setting STOPPING alone never ended the server: nothing calls exit() for that
                // state, so the old build kept running while the prompt said it was restarting
                // (seen on an emulator, #729). Stop it for real and start one on this build,
                // once, with the user's normal start method.
                restartStaleServer()
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        splash.setOnExitAnimationListener { provider ->
            // Some OEM/Android 15 builds return a non-null typed View that is actually null
            // at runtime (platform nullability contract violation).
            // We use safe casting to Any? to prevent R8 from eliding the null check.
            try {
                val iconViewAny: Any? = provider.iconView
                if (iconViewAny is android.view.View) {
                    val animator = iconViewAny.animate()
                    if (animator != null) {
                        animator
                            .alpha(0f)
                            .scaleX(0.8f)
                            .scaleY(0.8f)
                            .setDuration(ShizukuSettings.scaledAnimationDuration(200))
                            .setInterpolator(af.shizuku.manager.utils.MotionUtils.STANDARD_ACCELERATE)
                            .withEndAction { provider.remove() }
                            .start()
                    } else {
                        provider.remove()
                    }
                } else {
                    provider.remove()
                }
            } catch (_: Exception) {
                runCatching { provider.remove() }
            }
        }
        super.onCreate(savedInstanceState)
        // AppActivity.onCreate() now handles enableEdgeToEdge() for all activities (including
        // the Android 15+ enforcement path). The redundant setDecorFitsSystemWindows() call that
        // was here previously caused inconsistent window state with other activities and contributed
        // to the Explode transition crash on Android 16 (#483).
        if (ShizukuSettings.isBlurUiEnabled() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            window.setBackgroundBlurRadius(30)
        }

        var isEditMode by mutableStateOf(HomeEditMode.isActive)
        val recyclerView =
            RecyclerView(this).apply {
                id = android.R.id.list
                clipToPadding = false
            }

        setContent {
            val context = LocalContext.current
            af.shizuku.core.ui.compose.AppTheme(
                isExpressiveMotion =
                    af.shizuku.manager.ShizukuSettings
                        .isExpressiveMotionScheme(),
                motionScheme =
                    af.shizuku.manager.utils.DesignMotion
                        .composeScheme(),
                darkTheme = androidx.compose.foundation.isSystemInDarkTheme(),
                isBlackNightTheme =
                    af.shizuku.manager.app.ThemeHelper
                        .isBlackNightTheme(context),
                isAmoledPlus = isAmoledPlus,
                isOneUi = isOneUi,
                isBoldTypography = ShizukuSettings.isBoldTypographyEnabled(),
                isHighContrast = ShizukuSettings.isHighContrastEnabled(),
                isRoundedEdges = isRoundedEdges,
            ) {
                HomeScreen(
                    isEditMode = isEditMode,
                    isOneHanded = isOneHanded,
                    isOneUi = isOneUi,
                    isServerRunning = isServerRunning,
                    onStopClick = { showStopServerDialog(this) },
                    onSettingsClick = {
                        startWithSceneTransition(Intent(this, SettingsActivity::class.java))
                    },
                    onHelpClick = {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.settings_shizuku_plus_features)
                            .setMessage(getString(R.string.help_general_plus_summary).toHtml())
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    },
                    onDoneClick = { HomeEditMode.exit() },
                    onRestoreHomeCards = {
                        // No confirm dialog: restore now, and Undo brings the old layout back.
                        val before = adapter.snapshotCards()
                        adapter.restoreAllCards()
                        SnackbarHelper.show(
                            this,
                            findViewById(android.R.id.content),
                            getString(R.string.home_restore_default_success),
                            duration = Snackbar.LENGTH_LONG,
                            actionText = getString(R.string.home_card_moved_undo),
                            action = { adapter.restoreCards(before) },
                        )
                    },
                    recyclerViewProvider = { ctx, paddingValues ->
                        val density = ctx.resources.displayMetrics.density
                        recyclerView.apply {
                            setPadding(
                                paddingLeft,
                                (paddingValues.calculateTopPadding().value * density).toInt(),
                                paddingRight,
                                (paddingValues.calculateBottomPadding().value * density).toInt(),
                            )
                        }
                    },
                )
            }
        }

        when (intent?.getStringExtra("shortcut_action")) {
            "start_wireless_adb" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    AdbDialogFragment().show(supportFragmentManager)
                }
            "open_terminal" -> startWithSceneTransition(android.content.Intent(this, af.shizuku.manager.shell.ShellTutorialActivity::class.java))
        }

        // Initial status load
        homeModel.reload()

        homeModel.onEach(HomeState::serviceStatus) {
            if (it is Success) {
                val status = it.invoke()
                val previouslyRunning = wasServiceRunning
                wasServiceRunning = status.isRunning

                // If the service is already running, mark the auto-restart guard so a subsequent
                // manual stop in the same session does not trigger an unwanted re-start.
                if (status.isRunning) autoRestartAttempted = true

                // Auto-reconnect: only when the user has explicitly enabled it in Settings.
                // Gated on isAutoReconnectMdnsEnabled() (default OFF) so a fresh install
                // never silently attempts ADB without user consent.
                if (!status.isRunning &&
                    !autoRestartAttempted &&
                    ShizukuSettings.isAutoReconnectMdnsEnabled() &&
                    !af.shizuku.manager.adb.AdbAuthWait
                        .isUnanswered() &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ADB &&
                    checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
                ) {
                    val sysPropPort = EnvironmentUtils.getAdbTcpPort()
                    val discoveredPort = withState(homeModel) { s -> s.discoveredAdbPort }
                    val hasLivePort = sysPropPort in 1..65535 || discoveredPort in 1..65535
                    if (hasLivePort) {
                        autoRestartAttempted = true
                        AdbStartWorker.enqueue(this)
                    }
                }

                adapter.updateData()
                if (status.isRunning) {
                    // Only fills in a launch mode nobody has recorded yet. An explicit start already
                    // stored its own, and a server reached another way must not rewrite it.
                    val stored = ShizukuSettings.getLastLaunchMode()
                    val inferred =
                        af.shizuku.manager.home.StartPlanner
                            .modeAfterObserving(stored, running = true, uid = status.uid)
                    if (inferred != stored) ShizukuSettings.setLastLaunchMode(inferred)
                }

                if (status.isRunning && previouslyRunning == false) {
                    recyclerView.post {
                        val view = recyclerView
                        if (!view.isAttachedToWindow) return@post

                        if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                            val statusCard = view.findViewHolderForAdapterPosition(0)?.itemView
                            val cx = view.width / 2
                            val cy = statusCard?.let { it.top + it.height / 2 } ?: 100
                            val finalRadius = kotlin.math.hypot(view.width.toDouble(), view.height.toDouble()).toFloat()

                            // OneUI 8+ uses more "elastic" easing (0.22, 1, 0.36, 1)
                            val interpolator =
                                if (EnvironmentUtils.isOneUi8()) {
                                    androidx.core.view.animation.PathInterpolatorCompat
                                        .create(0.22f, 1f, 0.36f, 1f)
                                } else {
                                    androidx.core.view.animation.PathInterpolatorCompat
                                        .create(0.2f, 0f, 0f, 1f)
                                }

                            android.view.ViewAnimationUtils.createCircularReveal(view, cx, cy, 0f, finalRadius).apply {
                                duration = ShizukuSettings.scaledAnimationDuration(if (EnvironmentUtils.isOneUi8()) 800L else 600L)
                                this.interpolator = interpolator
                                start()
                            }
                        }

                        HapticUtils.success(view)
                    }
                } else if (!status.isRunning && previouslyRunning == true) {
                    recyclerView.post {
                        val view = recyclerView
                        if (!view.isAttachedToWindow) return@post
                        HapticUtils.error(view)
                    }
                }
            }
        }

        homeModel.onEach(HomeState::shouldShowBatteryOptimizationSnackbar) {
            if (it) {
                SnackbarHelper.show(
                    this,
                    findViewById(android.R.id.content) ?: window.decorView,
                    msg = getString(R.string.snackbar_battery_optimization_home),
                    duration = Snackbar.LENGTH_INDEFINITE,
                    actionText = getString(R.string.snackbar_action_fix),
                    action = {
                        lifecycleScope.launch {
                            // Apply the exemptions ourselves when Shizuku/root is available; only
                            // hand off to the OEM/system screen if that is not enough.
                            if (af.shizuku.manager.utils.DeviceOptimizer
                                    .protectSelf(this@HomeActivity)
                            ) {
                                homeModel.checkBatteryOptimization()
                            } else {
                                // Whatever the user does there can't be read back reliably (Samsung's
                                // lists are private), so stop asking for a while.
                                af.shizuku.manager.utils.DeviceOptimizer
                                    .snoozeNag(7)
                                if (EnvironmentUtils.isSamsung()) {
                                    SettingsPage.Samsung.DeviceCareBattery.launch(this@HomeActivity)
                                } else {
                                    SettingsHelper.requestIgnoreBatteryOptimizations(this@HomeActivity, null)
                                }
                            }
                        }
                    },
                    onDismiss = { event ->
                        // Swiped away / replaced without acting: don't bring it back on every launch.
                        if (event != Snackbar.Callback.DISMISS_EVENT_ACTION && event != Snackbar.Callback.DISMISS_EVENT_CONSECUTIVE) {
                            af.shizuku.manager.utils.DeviceOptimizer
                                .snoozeNag(3)
                        }
                    },
                )
            }
        }
        homeModel.checkBatteryOptimization()

        // Samsung Auto Blocker hint: only when Auto Blocker is actually on (it blocks ADB), and at
        // most once per session. It used to show on every launch, from the first "not running"
        // status before the service connected, whether Auto Blocker was on or not.
        if (EnvironmentUtils.isSamsung() && EnvironmentUtils.getOneUiVersion() >= 6) {
            homeModel.onEach(HomeState::serviceStatus) {
                if (!autoBlockerSnackbarShown && it is Success && it.invoke().isRunning == false) {
                    autoBlockerSnackbarShown = true
                    lifecycleScope.launch {
                        val on =
                            withContext(Dispatchers.IO) {
                                af.shizuku.manager.utils.SamsungAutoBlocker
                                    .state(applicationContext) == af.shizuku.manager.utils.SamsungAutoBlocker.State.ON
                            }
                        if (on && !isFinishing && !ShizukuStateMachine.isRunning()) showAutoBlockerSnackbar()
                    }
                }
            }
        }

        appsModel.grantedCount.observe(this) {
            if (it.status == Status.SUCCESS) {
                homeModel.updateGrantedAppCount(it.data ?: 0)
                adapter.updateData()
            }
        }

        requestNotificationPermissionIfNeeded()

        // Check for updates on app startup (if enabled)
        checkForUpdates()

        // Responsive grid for large screens and DeX (#76) - single column on phones preserves
        // the original Shizuku look, 2 columns kicks in on tablets/landscape/DeX where a single
        // column of cards leaves most of the width empty.
        val spanCount =
            if (resources.configuration.screenWidthDp >= 600) {
                2
            } else {
                1
            }
        val layoutManager = androidx.recyclerview.widget.GridLayoutManager(this, spanCount)
        layoutManager.spanSizeLookup =
            object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                // The status card and alert/start banners always take the full width for visibility.
                override fun getSpanSize(position: Int): Int {
                    if (spanCount == 1) return 1
                    val id = adapter.getItemId(position)
                    return if (id == HomeAdapter.ID_STATUS ||
                        id == HomeAdapter.ID_START_VIA_STOCK ||
                        id == HomeAdapter.ID_ADB_PERMISSION_LIMITED ||
                        id == HomeAdapter.ID_APPS
                    ) {
                        spanCount
                    } else {
                        1
                    }
                }
            }
        recyclerView.layoutManager = layoutManager

        // Samsung DeX Specific: add 'sidebar' feel with larger horizontal margins
        val isDeX = EnvironmentUtils.isSamsung() && EnvironmentUtils.isDeX(this)
        val dexPadding = if (isDeX) (48 * resources.displayMetrics.density).toInt() else 0

        recyclerView.adapter = adapter
        recyclerView.itemAnimator = FluidMoveAnimator().apply { supportsChangeAnimations = false }
        recyclerView.fixEdgeEffect()

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(recyclerView) { v, insets ->
            val systemBars =
                insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type
                        .systemBars() or
                        androidx.core.view.WindowInsetsCompat.Type
                            .displayCutout(),
                )
            val navClearance =
                if (af.shizuku.manager.ShizukuSettings
                        .isFloatingNavBarEnabled()
                ) {
                    af.shizuku.manager.widget.FloatingNavBar
                        .contentClearancePx(this)
                } else {
                    (16 * resources.displayMetrics.density).toInt()
                }
            v.setPadding(
                systemBars.left + dexPadding,
                v.paddingTop,
                systemBars.right + dexPadding,
                systemBars.bottom + navClearance,
            )
            insets
        }

        adapter.onCardVisibilityChanged = { hidden, undo ->
            SnackbarHelper.show(
                this,
                findViewById(android.R.id.content) ?: window.decorView,
                msg = getString(if (hidden) R.string.home_card_hidden else R.string.home_card_shown),
                duration = Snackbar.LENGTH_LONG,
                actionText = getString(R.string.home_card_moved_undo),
                action = undo,
            )
        }
        // Brings back the hidden cards in their current order. Backup stays opt-in.
        adapter.onRestoreAllCards = {
            ShizukuSettings.setHiddenHomeCards(emptySet())
            adapter.updateData()
        }

        val cardSpacing =
            if (HomeCompact.enabled) {
                HomeCompact.CARD_SPACING_DP * resources.displayMetrics.density
            } else {
                resources.getDimension(R.dimen.card_spacing)
            }
        val marginHorizontal = resources.getDimension(R.dimen.margin_horizontal)
        val marginVertical = resources.getDimension(R.dimen.margin_vertical)

        recyclerView.addItemDecoration(HomeCardSpacingDecoration(cardSpacing, marginHorizontal, marginVertical))
        if (compactCards) {
            // Each card is styled once, the first time it's attached (it keeps the style when
            // recycled).
            recyclerView.addOnChildAttachStateChangeListener(
                object : RecyclerView.OnChildAttachStateChangeListener {
                    override fun onChildViewAttachedToWindow(view: View) {
                        if (view.getTag(R.id.tag_home_compact) == true) return
                        view.setTag(R.id.tag_home_compact, true)
                        HomeCompact.apply(view)
                    }

                    override fun onChildViewDetachedFromWindow(view: View) {}
                },
            )
        }

        // Drag-to-reorder support

        /** M3E shape morph: the held card's corners grow while lifted and settle back on drop. */
        fun morphCardRadius(
            itemView: View,
            lifted: Boolean,
        ) {
            val card = itemView as? com.google.android.material.card.MaterialCardView ?: return
            val rest = (card.getTag(R.id.tag_card_rest_radius) as? Float) ?: card.radius.also { card.setTag(R.id.tag_card_rest_radius, it) }
            val density = resources.displayMetrics.density
            val target = if (lifted) maxOf(rest * 1.5f, rest + 12f * density).coerceAtMost(40f * density) else rest
            card.springTo(
                CardRadiusProperty,
                target,
                if (lifted) MaterialR.attr.motionSpringFastSpatial else MaterialR.attr.motionSpringDefaultSpatial,
            )
        }

        /** Fluid layering: while a card is held the rest recede a little, so it reads as lifted above them. */
        fun dimNeighbours(held: View?) {
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                if (child === held) continue
                val pos = recyclerView.getChildAdapterPosition(child)
                if (pos == RecyclerView.NO_POSITION || !adapter.isDraggable(pos)) continue
                child.springTo(SpringAnimation.SCALE_X, 0.97f, MaterialR.attr.motionSpringDefaultSpatial)
                child.springTo(SpringAnimation.SCALE_Y, 0.97f, MaterialR.attr.motionSpringDefaultSpatial)
                child.springTo(SpringAnimation.ALPHA, 0.8f, MaterialR.attr.motionSpringDefaultEffects)
            }
        }
        restoreNeighbours = {
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                if (child.alpha == 1f && child.scaleX == 1f) continue
                child.springTo(SpringAnimation.SCALE_X, 1f, MaterialR.attr.motionSpringDefaultSpatial)
                child.springTo(SpringAnimation.SCALE_Y, 1f, MaterialR.attr.motionSpringDefaultSpatial)
                child.springTo(SpringAnimation.ALPHA, 1f, MaterialR.attr.motionSpringDefaultEffects)
            }
        }

        // Tracks whether a finger is down, so a hold's delayed drag only starts if it still is.
        var fingerDown = false
        recyclerView.addOnItemTouchListener(
            object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(
                    rv: RecyclerView,
                    e: android.view.MotionEvent,
                ): Boolean {
                    fingerDown = e.actionMasked != android.view.MotionEvent.ACTION_UP && e.actionMasked != android.view.MotionEvent.ACTION_CANCEL
                    return false
                }
            },
        )

        val dragCallback =
            object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN,
                0,
            ) {
                // Holding any draggable card picks it up straight away; the holder's own long-click
                // still enters edit mode, so hold -> edit mode -> drag is a single gesture. The
                // drag handle path (startDragCallback) keeps working for edit mode's explicit grip.
                // Titles-only styles shrink the cards first, so a hold from normal mode enters edit mode
                // and the drag starts once they've shrunk (see holdToDragCallback); picking a card up
                // before that would shift it under the finger.
                override fun isLongPressDragEnabled() =
                    !ShizukuSettings.isHomeLayoutLocked() &&
                        (!ShizukuSettings.isHomeDragCompact() || HomeEditMode.isActive)

                // Fluid: a slightly longer, distance-scaled settle for the dropped card.
                override fun getAnimationDuration(
                    recyclerView: RecyclerView,
                    animationType: Int,
                    animateDx: Float,
                    animateDy: Float,
                ): Long {
                    if (!ShizukuSettings.isHomeDragFluid()) return super.getAnimationDuration(recyclerView, animationType, animateDx, animateDy)
                    val dp = kotlin.math.abs(animateDy) / resources.displayMetrics.density
                    return ShizukuSettings.scaledAnimationDuration((200 + dp * 0.5f).toLong().coerceAtMost(340))
                }

                private var lastDragY = 0f
                private var tilt = 0f

                // Fluid: the held card leans a little into the direction it's travelling.
                override fun onChildDraw(
                    c: android.graphics.Canvas,
                    rv: RecyclerView,
                    vh: RecyclerView.ViewHolder,
                    dX: Float,
                    dY: Float,
                    actionState: Int,
                    isCurrentlyActive: Boolean,
                ) {
                    super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
                    if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && isCurrentlyActive && ShizukuSettings.isHomeDragFluid()) {
                        val target = ((dY - lastDragY) * 0.12f).coerceIn(-2f, 2f)
                        lastDragY = dY
                        tilt += (target - tilt) * 0.25f
                        vh.itemView.rotation = tilt
                    }
                }

                // Set when a card actually changed places during this drag (Quick card moves).
                private var movedThisDrag = false

                // Card order when the drag began, for the Undo after a move.
                private var orderAtDragStart: List<Long> = emptyList()

                override fun getMovementFlags(
                    rv: RecyclerView,
                    vh: RecyclerView.ViewHolder,
                ): Int =
                    if (adapter.isDraggable(vh.bindingAdapterPosition)) {
                        // Wide layouts lay cards out in a grid, where neighbours sit to the sides.
                        val sideways = if (spanCount > 1) ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT else 0
                        makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN or sideways, 0)
                    } else {
                        makeMovementFlags(0, 0)
                    }

                // chooseDropTarget below has its own hysteresis (the center has to cross), so a
                // small threshold just makes the first swap come sooner.
                override fun getMoveThreshold(viewHolder: RecyclerView.ViewHolder): Float = 0.15f

                override fun interpolateOutOfBoundsScroll(
                    recyclerView: RecyclerView,
                    viewSize: Int,
                    viewSizeOutOfBounds: Int,
                    totalSize: Int,
                    msSinceStartDirChange: Long,
                ): Int {
                    val standard = super.interpolateOutOfBoundsScroll(recyclerView, viewSize, viewSizeOutOfBounds, totalSize, msSinceStartDirChange)
                    val direction = if (viewSizeOutOfBounds > 0) 1 else -1
                    // Ease in over the first 400 ms at an edge so brushing it doesn't shoot the list away.
                    val ease = (msSinceStartDirChange / 400f).coerceIn(0.25f, 1f)
                    val capped = (kotlin.math.min(kotlin.math.abs(standard), (20 * resources.displayMetrics.density).toInt()) * ease).toInt().coerceAtLeast(1)
                    return capped * direction
                }

                override fun onMove(
                    rv: RecyclerView,
                    src: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder,
                ): Boolean {
                    if (!adapter.isDraggable(target.bindingAdapterPosition)) return false
                    adapter.moveItem(src.bindingAdapterPosition, target.bindingAdapterPosition)
                    movedThisDrag = true
                    HapticUtils.segmentTick(src.itemView)
                    return true
                }

                // Fixed cards (status, alerts) never trade places, so don't offer them as targets.
                override fun canDropOver(
                    rv: RecyclerView,
                    current: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder,
                ) = adapter.isDraggable(target.bindingAdapterPosition)

                /**
                 * One column: the card goes to the slot it would land nearest to (HomeDragTarget),
                 * so it trades places about half way over a neighbour instead of once it covers it.
                 * Grid: only cards ahead of the drag qualify, once the held card's center is inside
                 * them; when a fast drag crosses several, the farthest one is taken.
                 */
                override fun chooseDropTarget(
                    selected: RecyclerView.ViewHolder,
                    dropTargets: MutableList<RecyclerView.ViewHolder>,
                    curX: Int,
                    curY: Int,
                ): RecyclerView.ViewHolder? {
                    val view = selected.itemView
                    if (spanCount <= 1) {
                        val i =
                            HomeDragTarget.choose(
                                heldTop = curY,
                                slotTop = view.top,
                                heldHeight = view.height,
                                targetTops = IntArray(dropTargets.size) { dropTargets[it].itemView.top },
                                targetBottoms = IntArray(dropTargets.size) { dropTargets[it].itemView.bottom },
                                band = (8 * resources.displayMetrics.density).toInt(),
                            )
                        return dropTargets.getOrNull(i)
                    }
                    val centerX = curX + view.width / 2
                    val centerY = curY + view.height / 2
                    val dx = curX - view.left
                    val dy = curY - view.top
                    var best: RecyclerView.ViewHolder? = null
                    var bestDistance = -1
                    for (target in dropTargets) {
                        val t = target.itemView
                        val crossed = centerX in t.left..t.right && centerY in t.top..t.bottom
                        // The target must lie the way the card is going, too.
                        val ahead = (t.left - view.left) * dx >= 0 && (t.top - view.top) * dy >= 0
                        if (!crossed || !ahead) continue
                        val distance = kotlin.math.abs(t.top - view.top) + kotlin.math.abs(t.left - view.left)
                        if (distance > bestDistance) {
                            bestDistance = distance
                            best = target
                        }
                    }
                    return best
                }

                override fun onSelectedChanged(
                    viewHolder: RecyclerView.ViewHolder?,
                    actionState: Int,
                ) {
                    super.onSelectedChanged(viewHolder, actionState)
                    if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                        // Block updateData's notifyDataSetChanged before entering edit mode so the
                        // full rebind doesn't race with the active drag gesture.
                        adapter.isDragging = true
                        movedThisDrag = false
                        orderAtDragStart = adapter.orderSnapshot()
                        HomeEditMode.beginHold()
                        HomeEditMode.enter()
                        for (i in 0 until recyclerView.childCount) {
                            val child = recyclerView.getChildAt(i)
                            val pos = recyclerView.getChildAdapterPosition(child)
                            if (pos != androidx.recyclerview.widget.RecyclerView.NO_POSITION && adapter.isDraggable(pos)) {
                                HomeEditMode.applyOverlayDirect(child)
                            }
                        }
                        lastDragY = 0f
                        tilt = 0f
                        if (ShizukuSettings.isHomeDragFluid()) dimNeighbours(viewHolder?.itemView)
                        viewHolder?.itemView?.let { card ->
                            // The press feedback leaves a lifted card's scale to the drag.
                            card.setTag(R.id.tag_drag_lifted, true)
                            HapticUtils.dragStart(card)
                            (card as? com.google.android.material.card.MaterialCardView)?.cardElevation = 6f * resources.displayMetrics.density
                            if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                                morphCardRadius(card, lifted = true)
                                // A small lift: at 1.06 the held card covered its neighbours' gaps.
                                card.springTo(SpringAnimation.SCALE_X, 1.03f, MaterialR.attr.motionSpringFastSpatial)
                                card.springTo(SpringAnimation.SCALE_Y, 1.03f, MaterialR.attr.motionSpringFastSpatial)
                                // Lifted with elevation, not transparency, so neighbours don't show through.
                                card.springTo(SpringAnimation.TRANSLATION_Z, 8f * resources.displayMetrics.density, MaterialR.attr.motionSpringFastEffects)
                            }
                        }
                    } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                        adapter.isDragging = false
                    }
                }

                override fun onSwiped(
                    vh: RecyclerView.ViewHolder,
                    direction: Int,
                ) {}

                override fun clearView(
                    rv: RecyclerView,
                    vh: RecyclerView.ViewHolder,
                ) {
                    super.clearView(rv, vh)
                    adapter.isDragging = false
                    vh.itemView.setTag(R.id.tag_drag_lifted, null)
                    HapticUtils.gestureEnd(vh.itemView)
                    morphCardRadius(vh.itemView, lifted = false)
                    (vh.itemView as? com.google.android.material.card.MaterialCardView)?.cardElevation = 0f
                    // Settles with the spatial spring's bounce; alpha and elevation never overshoot.
                    vh.itemView.springTo(SpringAnimation.SCALE_X, 1f, MaterialR.attr.motionSpringDefaultSpatial)
                    vh.itemView.springTo(SpringAnimation.SCALE_Y, 1f, MaterialR.attr.motionSpringDefaultSpatial)
                    vh.itemView.springTo(SpringAnimation.ALPHA, 1f, MaterialR.attr.motionSpringDefaultEffects)
                    vh.itemView.springTo(SpringAnimation.TRANSLATION_Z, 0f, MaterialR.attr.motionSpringDefaultEffects)
                    restoreNeighbours()
                    vh.itemView.springTo(SpringAnimation.ROTATION, 0f, MaterialR.attr.motionSpringDefaultSpatial)
                    adapter.persistCardOrder()
                    val before = orderAtDragStart
                    if (movedThisDrag && before.isNotEmpty() && before != adapter.orderSnapshot()) {
                        SnackbarHelper.show(
                            this@HomeActivity,
                            findViewById(android.R.id.content) ?: window.decorView,
                            msg = getString(R.string.home_card_moved),
                            duration = Snackbar.LENGTH_LONG,
                            actionText = getString(R.string.home_card_moved_undo),
                            action = { adapter.restoreOrder(before) },
                        )
                    }
                    // Quick card moves: a hold that moved a card is a finished move, not a trip
                    // into edit mode. A hold without a move still opens edit mode.
                    if (movedThisDrag && HomeEditMode.enteredByHold && ShizukuSettings.isHomeQuickMoveEnabled()) {
                        HomeEditMode.exit()
                    }
                    movedThisDrag = false
                    // Fluid: let the drop settle before every card is rebound.
                    vh.itemView.postDelayed(
                        {
                            if (!adapter.isDragging) {
                                adapter.updateData()
                            }
                        },
                        if (ShizukuSettings.isHomeDragFluid()) 340L else 0L,
                    )
                }
            }
        val itemTouchHelper = ItemTouchHelper(dragCallback)
        itemTouchHelper.attachToRecyclerView(recyclerView)

        HomeEditMode.startDragCallback = { vh -> itemTouchHelper.startDrag(vh) }
        HomeEditMode.holdToDragCallback = { vh ->
            if (ShizukuSettings.isHomeDragCompact()) {
                // Keep the Compose host from taking the gesture while the cards shrink.
                recyclerView.parent?.requestDisallowInterceptTouchEvent(true)
                recyclerView.postDelayed(
                    {
                        if (fingerDown && HomeEditMode.isActive && vh.bindingAdapterPosition != RecyclerView.NO_POSITION && vh.itemView.parent === recyclerView) {
                            itemTouchHelper.startDrag(vh)
                        }
                    },
                    ShizukuSettings.scaledAnimationDuration(260),
                )
            }
        }
        HomeEditMode.moveCardCallback = { view, delta ->
            val from = recyclerView.getChildAdapterPosition(view)
            val to = from + delta
            if (from != RecyclerView.NO_POSITION && adapter.isDraggable(from) && adapter.isDraggable(to)) {
                adapter.moveItem(from, to)
                adapter.persistCardOrder()
                adapter.updateData()
                HapticUtils.segmentTick(view)
                view.announceForAccessibility(
                    if (delta < 0) {
                        view.context.getString(R.string.accessibility_move_card_up)
                    } else {
                        view.context.getString(R.string.accessibility_move_card_down)
                    },
                )
                true
            } else {
                false
            }
        }
        HomeEditMode.exit()

        // Predictive back support for edit mode with expressive M3 scaling
        val backCallback =
            object : androidx.activity.OnBackPressedCallback(HomeEditMode.isActive) {
                private var backThresholdReached = false

                override fun handleOnBackProgressed(backEvent: androidx.activity.BackEventCompat) {
                    // NaN on some OEM builds (SHIZUKUPLUS-B1).
                    val progress = backEvent.progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return

                    if (progress > 0.1f && !backThresholdReached) {
                        backThresholdReached = true
                        HapticUtils.gestureThreshold(recyclerView)
                    } else if (progress <= 0.1f && backThresholdReached) {
                        backThresholdReached = false
                        HapticUtils.gestureThresholdRelease(recyclerView)
                    }

                    if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                        // Subtle parabolic scale and alpha for more "physical" feel
                        val scale = 1f - (0.08f * progress * progress)
                        recyclerView.scaleX = scale
                        recyclerView.scaleY = scale
                        recyclerView.alpha = 1f - (0.15f * progress)
                    }
                }

                override fun handleOnBackPressed() {
                    backThresholdReached = false
                    if (HomeEditMode.isActive) {
                        HomeEditMode.exit()
                        if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                            val animator = recyclerView.animate()
                            if (animator != null) {
                                animator
                                    .scaleX(1f)
                                    .scaleY(1f)
                                    .alpha(1f)
                                    .setDuration(ShizukuSettings.scaledAnimationDuration(400))
                                    .setInterpolator(
                                        androidx.core.view.animation.PathInterpolatorCompat
                                            .create(0.2f, 0f, 0f, 1f),
                                    ).start()
                            } else {
                                recyclerView.scaleX = 1f
                                recyclerView.scaleY = 1f
                                recyclerView.alpha = 1f
                            }
                        }
                    }
                }

                override fun handleOnBackCancelled() {
                    if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                        val animator = recyclerView.animate()
                        if (animator != null) {
                            animator
                                .scaleX(1f)
                                .scaleY(1f)
                                .alpha(1f)
                                .setDuration(ShizukuSettings.scaledAnimationDuration(300))
                                .setInterpolator(android.view.animation.DecelerateInterpolator())
                                .start()
                        } else {
                            recyclerView.scaleX = 1f
                            recyclerView.scaleY = 1f
                            recyclerView.alpha = 1f
                        }
                    }
                }
            }
        onBackPressedDispatcher.addCallback(this, backCallback)

        val onEditModeChanged: () -> Unit = {
            HomeTitleOnly.applyAll(recyclerView, { adapter.isDraggable(it) }, animate = true)
            if (!HomeEditMode.isActive) restoreNeighbours()
            if (HomeEditMode.isActive) HapticUtils.gestureStart(recyclerView) else HapticUtils.gestureEnd(recyclerView)
            // Update Compose state and back callback immediately so the bar and handles
            // animate in sync. The adapter updateData() keeps its 150ms guard so that a
            // long-press-to-drag gesture has time to set isDragging = true before the
            // notifyDataSetChanged fires (preventing a mid-drag full rebind).
            isEditMode = HomeEditMode.isActive
            backCallback.isEnabled = HomeEditMode.isActive
            lifecycleScope.launch {
                delay(150)
                homeModel.setEditMode(HomeEditMode.isActive)
                adapter.updateData()
            }
        }
        editModeListener = onEditModeChanged
        HomeEditMode.addListener(onEditModeChanged)

        ShizukuStateMachine.addListener(stateListener)
        ShizukuStateMachine.onServerRejectsManager = rejectsManagerCallback
        ShizukuSettings.getPreferences()?.registerOnSharedPreferenceChangeListener(appearanceChangeListener)

        // The status card shows the current problem; rebind it when that changes.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                af.shizuku.manager.utils.ShizukuIssues.current
                    .drop(1)
                    .collect { if (adapter.itemCount > 0) adapter.notifyItemChanged(0) }
            }
        }

        maybeAskCrashReporting(savedInstanceState)
        maybeReviewInDevelopmentFeatures(savedInstanceState)

        // Handle cold-start launch from the ADB pairing success notification.
        // onNewIntent() is only called when the activity already exists; when the app
        // is not running the system calls onCreate() with the launch intent instead.
        if (intent?.getBooleanExtra(HomeActivity.EXTRA_START_SERVICE_VIA_WADB, false) == true) {
            handleStartViaMdnsNotification()
        }
        handleUpdateIntent(intent)
    }

    private fun handleUpdateIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == ACTION_SHOW_UPDATE) {
            // From the background check's notification: check now, past the once-a-day gate.
            checkForUpdates(force = true)
            return
        }
        if (action != UpdateManager.ACTION_MIGRATE_UPDATE && action != UpdateManager.ACTION_SIGNATURE_MISMATCH) return
        val filePath = intent.getStringExtra(UpdateManager.EXTRA_UPDATE_FILE_PATH) ?: return
        val file = java.io.File(filePath)
        if (!file.exists()) return

        // This activity is exported: act only on the APK this app downloaded and notified about,
        // never on a path another app put in the intent.
        lifecycleScope.launch {
            val hash = withContext(Dispatchers.IO) { UpdateManager.pendingUpdateHash(this@HomeActivity, file) }
            if (hash == null) {
                Timber.w("Ignoring update intent for an APK this app didn't download")
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            when (action) {
                UpdateManager.ACTION_MIGRATE_UPDATE -> {
                    UpdateDialogHelper.showSignatureMismatchMigrateDialog(this@HomeActivity, file, hash)
                }
                UpdateManager.ACTION_SIGNATURE_MISMATCH -> {
                    UpdateDialogHelper.showSignatureMismatchManualDialog(this@HomeActivity)
                }
            }
        }
    }

    /** Once, for people who agreed to reports while the reporter was still part of the app. */
    private fun tellCrashReportingMoved() {
        com.google.android.material.dialog
            .MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_bug_report_24)
            .setTitle(R.string.crash_reporting_moved_title)
            .setMessage(R.string.crash_reporting_moved_message)
            .setNegativeButton(R.string.crash_reporting_moved_off) { _, _ ->
                ShizukuSettings.setCrashReportingEnabled(false)
            }.setPositiveButton(R.string.crash_reporting_moved_install) { _, _ ->
                af.shizuku.manager.settings.SettingsActivity
                    .openSentryPlugin(this)
            }.setOnDismissListener { ShizukuSettings.setCrashReportingMovedTold() }
            .show()
    }

    // Crash reporting is now an optional downloadable plugin chosen in onboarding or Modules & Plugins.
    private fun maybeAskCrashReporting(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) return
        // Nothing could be installed after a yes.
        if (!af.shizuku.manager.plugin.PluginManager
                .canInstallPlugins()
        ) {
            return
        }
        if (ShizukuSettings.isCrashReportingEnabled() &&
            !ShizukuSettings.isCrashReportingMovedTold() &&
            !af.shizuku.manager.plugin.PluginManager
                .isSentryPluginInstalled(this)
        ) {
            tellCrashReportingMoved()
            return
        }
        if (ShizukuSettings.isCrashReportingAsked() || !ShizukuSettings.isOnboardingSeen()) return
        com.google.android.material.dialog
            .MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_bug_report_24)
            .setTitle(R.string.crash_reporting_prompt_title)
            .setMessage(R.string.crash_reporting_prompt_message)
            .setNegativeButton(R.string.crash_reporting_prompt_no) { _, _ ->
                ShizukuSettings.setCrashReportingEnabled(false)
            }.setPositiveButton(R.string.crash_reporting_prompt_yes) { _, _ ->
                ShizukuSettings.setCrashReportingEnabled(true)
                ShizukuSettings.setCrashReportingMovedTold()
                af.shizuku.manager.settings.SettingsActivity
                    .openSentryPlugin(this)
            }.setCancelable(false)
            .show()
    }

    /**
     * Once after the update that turned the in-development Plus APIs off by default: lets anyone
     * who had them on keep them, and points them at GitHub to tell us what they use them for.
     */
    private fun maybeReviewInDevelopmentFeatures(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) return
        val wasOn = ShizukuSettings.IN_DEVELOPMENT_PLUS_KEYS.filter { it in ShizukuSettings.getInDevelopmentFeaturesToReview() }
        if (wasOn.isEmpty()) return
        val titles =
            mapOf(
                ShizukuSettings.Keys.KEY_WINDOW_MANAGER_PLUS_ENABLED to R.string.settings_window_manager_plus,
                ShizukuSettings.Keys.KEY_OVERLAY_MANAGER_PLUS_ENABLED to R.string.settings_overlay_manager_plus,
                ShizukuSettings.Keys.KEY_AI_CORE_PLUS_ENABLED to R.string.settings_ai_bridge_title,
                ShizukuSettings.Keys.KEY_AVF_MANAGER_ENABLED to R.string.settings_avf_manager_title,
                ShizukuSettings.Keys.KEY_CONTINUITY_BRIDGE_ENABLED to R.string.settings_continuity_bridge_title,
            )
        val pad = (24 * resources.displayMetrics.density).toInt()
        val boxes =
            wasOn.map { key ->
                com.google.android.material.checkbox
                    .MaterialCheckBox(this)
                    .apply { setText(titles.getValue(key)) }
            }
        val content =
            android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(
                    android.widget.TextView(this@HomeActivity).apply {
                        setText(R.string.in_dev_review_message)
                        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                        setPadding(0, 0, 0, pad / 2)
                    },
                )
                boxes.forEach(::addView)
            }

        fun kept() = wasOn.filterIndexed { i, _ -> boxes[i].isChecked }.toSet()
        com.google.android.material.dialog
            .MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_science_24)
            .setTitle(R.string.in_dev_review_title)
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.in_dev_review_save) { _, _ -> ShizukuSettings.finishInDevelopmentFeaturesReview(kept()) }
            .setNeutralButton(R.string.in_dev_review_share) { _, _ ->
                ShizukuSettings.finishInDevelopmentFeaturesReview(kept())
                val title = android.net.Uri.encode(getString(R.string.in_dev_review_issue_title))
                runCatching {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/thejaustin/ShizukuPlus/issues/new?template=feature_request.yml&title=$title"),
                        ),
                    )
                }
            }.setCancelable(false)
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val showDialog = intent.getBooleanExtra(HomeActivity.EXTRA_SHOW_PAIRING_DIALOG, false)
        if (showDialog) showAccessibilityDialog()

        if (intent.getBooleanExtra(HomeActivity.EXTRA_START_SERVICE_VIA_WADB, false)) {
            handleStartViaMdnsNotification()
        }
        handleUpdateIntent(intent)
    }

    private fun handleStartViaMdnsNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(AdbPairingService.NOTIFICATION_ID)
        val discoveredPort = withState(homeModel) { s -> s.discoveredAdbPort }
        StartWirelessAdbViewHolder.start(this, lifecycleScope, discoveredPort)
    }

    /** Compact Home cards as this screen was built; cards are styled once, when created. */
    private val compactCards = HomeCompact.enabled

    override fun onResume() {
        super.onResume()
        if (HomeCompact.enabled != compactCards) {
            recreate()
            return
        }
        // Sync one-handed mode, server running state, and OneUI theme compose state in case it changed while in settings.
        isOneHanded = ShizukuSettings.isOneHandedModeEnabled()
        isOneUi = ShizukuSettings.isOneUiThemeEnabled()
        isRoundedEdges = ShizukuSettings.isRoundedEdgesEnabled()
        isServerRunning = ShizukuStateMachine.isRunning()
        if (ShizukuSettings.isHomeLayoutLocked() && HomeEditMode.isActive && !HomeEditMode.wasForced) {
            HomeEditMode.exit()
        }
        // Synchronously rebind all visible cards so appearance-setting changes (icon style, shape
        // style, etc.) are visible immediately when returning from SettingsActivity. The async
        // checkServerStatus() / homeModel.reload() path updates service-status content but involves
        // a Loading → Success state cycle that completes AFTER the first frame is painted, so
        // without this call the user would see the stale style for one navigation round-trip.
        adapter.notifyDataSetChanged()
        checkServerStatus()
        appsModel.load()
        homeModel.checkBatteryOptimization()

        // Sync settings from peer app (Drop-In <-> Shizuku+) if peer was modified
        lifecycleScope.launch(Dispatchers.IO) {
            val synced =
                af.shizuku.manager.settings.SettingsShareManager
                    .checkAndPerformAutoSync(this@HomeActivity)
            if (synced) {
                ShizukuSettings.syncAllPlusFeaturesToServer()
                withContext(Dispatchers.Main) {
                    isOneHanded = ShizukuSettings.isOneHandedModeEnabled()
                    isOneUi = ShizukuSettings.isOneUiThemeEnabled()
                    isRoundedEdges = ShizukuSettings.isRoundedEdgesEnabled()
                    if (ShizukuSettings.isHomeLayoutLocked() && HomeEditMode.isActive && !HomeEditMode.wasForced) {
                        HomeEditMode.exit()
                    }
                    adapter.notifyDataSetChanged()
                    homeModel.reload()
                    appsModel.load()
                }
            }
        }
    }

    override fun onPause() {
        restoreNeighbours()
        super.onPause()
        SnackbarHelper.dismiss()
    }

    override fun invalidate() {
        // Mavericks state changed - individual property observers (onEach) handle specific updates
    }

    private fun checkServerStatus() {
        homeModel.reload()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ShizukuSettings.hasRequestedHomeNotificationPermission()) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        ShizukuSettings.setRequestedHomeNotificationPermission(true)
        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onDestroy() {
        editModeListener?.let(HomeEditMode::removeListener)
        editModeListener = null
        adapter.release()
        HomeEditMode.startDragCallback = null
        HomeEditMode.holdToDragCallback = null
        HomeEditMode.removeCardCallback = null
        HomeEditMode.moveCardCallback = null
        ShizukuStateMachine.removeListener(stateListener)
        if (ShizukuStateMachine.onServerRejectsManager === rejectsManagerCallback) ShizukuStateMachine.onServerRejectsManager = null
        ShizukuSettings.getPreferences()?.unregisterOnSharedPreferenceChangeListener(appearanceChangeListener)
        activeUpdateManager?.cancel()
        activeUpdateManager = null
        super.onDestroy()
    }

    /**
     * Check for updates on app startup and show popup dialog
     */
    private fun checkForUpdates(force: Boolean = false) {
        if (!force && !ShizukuSettings.isAutoUpdateEnabled()) {
            return
        }

        // Check if we've already checked today
        val lastCheckTime = ShizukuSettings.getLastUpdateCheckTime()
        val now = System.currentTimeMillis()
        val oneDayInMillis = 24 * 60 * 60 * 1000L

        if (!force && now - lastCheckTime < oneDayInMillis) {
            return
        }

        if (isFinishing || isDestroyed) return

        // Check for updates silently in background
        lifecycleScope.launch {
            try {
                val result = UpdateChecker.checkForUpdate(ShizukuSettings.getUpdateChannel())

                when (result) {
                    is UpdateChecker.CheckResult.UpdateAvailable -> {
                        ShizukuSettings.setLastUpdateCheckTime(now)
                        ShizukuSettings.setLastUpdateCheckFailed(false)
                        if (!isFinishing && !isDestroyed) showUpdateAvailableDialog(result.info)
                    }
                    is UpdateChecker.CheckResult.UpToDate -> {
                        ShizukuSettings.setLastUpdateCheckTime(now)
                        ShizukuSettings.setLastUpdateCheckFailed(false)
                    }
                    is UpdateChecker.CheckResult.NetworkError -> {
                        ShizukuSettings.setLastUpdateCheckFailed(true)
                    }
                }
            } catch (e: Exception) {
                Timber.tag("HomeActivity").e(e, "Unexpected error checking for update")
                ShizukuSettings.setLastUpdateCheckFailed(true)
            }
        }
    }

    /**
     * Show update available popup dialog
     */
    private fun showUpdateAvailableDialog(updateInfo: UpdateChecker.UpdateInfo) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_update_available, null)
        dialogView.findViewById<TextView>(R.id.update_version_name).text = "Version ${updateInfo.versionName}"
        dialogView.findViewById<TextView>(R.id.update_published_date).text =
            if (updateInfo.publishedAt.isNotEmpty()) {
                "Published: ${UpdateChecker.formatPublishedDate(updateInfo.publishedAt)}"
            } else {
                ""
            }
        // updateInfo.releaseNotes is the raw GitHub release body (Markdown) - render it instead
        // of dumping it as plain text, which showed literal "**", "###", "|...|" table syntax
        // and bracketed links to users. Drop the "Recent Releases" rollup (table/links meant for
        // the GitHub page, not a compact popup) the same way ChangelogDialogFragment does.
        val notesBody =
            updateInfo.releaseNotes
                .substringBefore("## 📦 Recent Releases")
                .let {
                    af.shizuku.manager.home.changelog.ChangelogParser
                        .plainify(it)
                }.trim()
                .ifEmpty { getString(R.string.update_no_release_notes) }
        val releaseNotesView = dialogView.findViewById<TextView>(R.id.update_release_notes)
        Markwon.create(this).setMarkdown(releaseNotesView, notesBody)
        releaseNotesView?.movementMethod = LinkMovementMethod.getInstance()

        val openReleases = {
            startActivity(
                android.content
                    .Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/thejaustin/ShizukuPlus/releases"),
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }

        val showInAppChangelog = {
            lifecycleScope.launch {
                val currentCode =
                    try {
                        packageManager.getPackageInfo(packageName, 0).versionCode
                    } catch (_: Exception) {
                        0
                    }
                val releases =
                    try {
                        UpdateChecker.fetchReleasesSince(sinceVersionCode = currentCode, maxReleases = 25)
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to fetch releases for in-app changelog")
                        emptyList()
                    }
                // The download can end after the app was left; a dialog can't be shown then (SHIZUKUPLUS-EF).
                if (!isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved) {
                    ChangelogDialogFragment
                        .newInstance(releases, updateInfo.versionName)
                        .show(supportFragmentManager, ChangelogDialogFragment.TAG)
                }
            }
        }

        val builder =
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.update_available_title)
                .setView(dialogView)
                .setNegativeButton(R.string.update_later, null)
                .setNeutralButton(R.string.update_release_notes) { _, _ -> showInAppChangelog() }

        if (updateInfo.requiresManualDownload) {
            builder.setPositiveButton(R.string.update_view_on_github) { _, _ -> openReleases() }
        } else {
            builder.setPositiveButton(R.string.update_download) { _, _ ->
                activeUpdateManager?.cancel()
                val mgr = UpdateManager(this).also { activeUpdateManager = it }
                UpdateDialogHelper.showDownloadProgressDialog(this, mgr, updateInfo)
            }
        }

        builder.show()
    }

    companion object {
        const val EXTRA_SHOW_PAIRING_DIALOG = "show_pairing_dialog"
        const val ACTION_SHOW_UPDATE = "af.shizuku.manager.action.SHOW_UPDATE"
        const val EXTRA_START_SERVICE_VIA_WADB = "start_service_via_wadb"

        /** How long a Restart waits for the old server to stop before it stops acting on the state. */
        private const val RESTART_WAIT_MS = 30_000L
    }
}

/** MaterialCardView corner radius as a spring property (the drag lift/drop morph). */
private object CardRadiusProperty : FloatPropertyCompat<android.view.View>("cardRadius") {
    override fun getValue(view: android.view.View): Float = (view as? com.google.android.material.card.MaterialCardView)?.radius ?: 0f

    override fun setValue(
        view: android.view.View,
        value: Float,
    ) {
        (view as? com.google.android.material.card.MaterialCardView)?.radius = value
    }
}

/**
 * Responsive edge and item spacing decoration for home cards across single-column
 * and multi-column grid layouts. Guarantees uniform horizontal margins for full-span
 * cards, symmetric spacing for multi-column spans, and consistent outer margins.
 */
private class HomeCardSpacingDecoration(
    private val cardSpacing: Float,
    private val marginHorizontal: Float,
    private val marginVertical: Float,
) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(
        outRect: android.graphics.Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        val adapter = parent.adapter ?: return
        val layoutManager = parent.layoutManager as? androidx.recyclerview.widget.GridLayoutManager
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) return

        val itemCount = adapter.itemCount
        val spanCount = layoutManager?.spanCount ?: 1
        val spanSizeLookup = layoutManager?.spanSizeLookup

        val spanIndex = spanSizeLookup?.getSpanIndex(position, spanCount) ?: 0
        val spanSize = spanSizeLookup?.getSpanSize(position) ?: 1
        val spanGroupIndex = spanSizeLookup?.getSpanGroupIndex(position, spanCount) ?: position
        val lastSpanGroupIndex = spanSizeLookup?.getSpanGroupIndex(itemCount - 1, spanCount) ?: (itemCount - 1)

        val halfSpacing = (cardSpacing / 2f).roundToInt()
        val marginH = marginHorizontal.roundToInt()
        val marginV = marginVertical.roundToInt()

        // Horizontal edge spacing: outer edges get marginH, inner column gaps get halfSpacing.
        // Full-width items (spanSize >= spanCount) get marginH on both left and right.
        outRect.left = if (spanIndex == 0) marginH else halfSpacing
        outRect.right = if (spanIndex + spanSize >= spanCount) marginH else halfSpacing

        // Vertical edge spacing: outer edges get marginV, inter-card gaps get halfSpacing.
        outRect.top = if (spanGroupIndex == 0) marginV else halfSpacing
        outRect.bottom = if (spanGroupIndex == lastSpanGroupIndex) marginV else halfSpacing
    }
}
