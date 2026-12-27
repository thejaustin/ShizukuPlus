package af.shizuku.manager

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.database.AppContextManager
import af.shizuku.manager.di.appModule
import af.shizuku.manager.service.WatchdogService
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.AppContextSettingsImpl
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import af.shizuku.manager.worker.RemoteDbSyncWorker
import af.shizuku.telemetry.Telemetry
import af.shizuku.telemetry.TelemetryLevel
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.work.Configuration
import com.airbnb.mvrx.Mavericks
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.core.util.BuildUtils.atLeast30
import rikka.material.app.LocaleDelegate
import rikka.shizuku.Shizuku
import timber.log.Timber

/**
 * Shizuku+ Application class
 *
 * Initialization order:
 * 1. Optional telemetry plugin (only if installed & enabled by user)
 * 2. Static components (native libraries)
 * 3. Settings and managers
 * 4. State machine
 */
class ShizukuApplication :
    Application(),
    Configuration.Provider {
    /** Background work tied to the process. A failure is logged instead of crashing the app. */
    private val appScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                kotlinx.coroutines.CoroutineExceptionHandler { _, t -> Timber.e(t, "Background task failed") },
        )

    // SharedPreferences only holds change listeners weakly - keep strong references here or they
    // get garbage collected and silently stop firing.
    private var peerSyncPrefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var keepAlivePrefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    companion object {
        lateinit var appContext: Context
            private set

        // Shizuku+ activities between onStart and onStop; above zero, the app is on screen.
        private val startedActivities =
            java.util.concurrent.atomic
                .AtomicInteger()

        /** Whether one of the app's own screens is showing (a toast then lands on it). */
        fun isOnScreen(): Boolean = startedActivities.get() > 0

        /** True only if libadb.so loaded successfully. ADB pairing features must check this. */
        var isAdbNativeAvailable: Boolean = false
            private set

        /**
         * Per-process Sentry event cap. A single device stuck in a crash/error loop can otherwise
         * emit hundreds of identical events in one session (one r1989 install produced 1143), which
         * drains the quota for no added signal — the first few events already capture the bug.
         */
        private val sentrySessionEventCount =
            java.util.concurrent.atomic
                .AtomicInteger(0)
        private const val MAX_SENTRY_EVENTS_PER_SESSION = 5
    }

    // WorkManager's own internal background thread (e.g. ForceStopRunnable's Room queries) can
    // throw on an unrecoverable device condition (observed: full-disk SQLiteFullException, which
    // WorkManager converts to an IllegalStateException) entirely inside library code, with no
    // ShizukuPlus frames in the stack. Without a custom TaskExecutor to catch it here, that
    // reaches the process-wide uncaught-exception handler and kills the whole app.
    private val workManagerTaskExecutor: java.util.concurrent.Executor by lazy {
        val delegate =
            java.util.concurrent.Executors
                .newFixedThreadPool(4)
        java.util.concurrent.Executor { command ->
            delegate.execute {
                try {
                    command.run()
                } catch (t: Throwable) {
                    // Before the first unlock WorkManager's database isn't there yet: expected.
                    val lockedStorage =
                        generateSequence(t) { it.cause }.take(8).any {
                            it.message?.contains("direct boot") == true || it.javaClass.simpleName == "SQLiteCantOpenDatabaseException"
                        }
                    if (lockedStorage) {
                        Timber.w(t, "WorkManager task failed before unlock")
                    } else {
                        Timber.e(t, "WorkManager task threw on internal executor")
                    }
                }
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setMinimumLoggingLevel(if (BuildConfig.DEBUG) android.util.Log.DEBUG else android.util.Log.INFO)
                .setTaskExecutor(workManagerTaskExecutor)
                .build()

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        appContext = base
        // Initialize ShizukuSettings as early as possible
        ShizukuSettings.initialize(base)
        // Before the AICore+ accessibility service can connect (it runs in this process).
        if (!af.shizuku.manager.dhizuku.DhizukuUserServiceHost
                .isHostProcess()
        ) {
            af.shizuku.manager.automation.AICoreAccessibilityHealer
                .recordBaseline(base)
        }
    }

    /**
     * Initialize the optional Sentry telemetry plugin if the user installed and enabled it.
     * Base APK contains zero Sentry SDK classes; when disabled or uninstalled, [Telemetry]
     * stays bound to [af.shizuku.telemetry.NoOpTelemetryPlugin].
     */
    internal fun initializeTelemetryPlugin() {
        if (!ShizukuSettings.isCrashReportingEnabled()) {
            Timber.i("Crash reporting is off")
            Telemetry.detach()
            return
        }
        if (Telemetry.isActive()) return

        af.shizuku.manager.utils.SentryEventDeduper
            .resetIfWindowExpired()

        if (ShizukuSettings.isSentryLimitReached()) {
            Timber.i("Telemetry quota reached, skipping plugin initialization")
            return
        }

        try {
            af.shizuku.manager.plugin.PluginManager
                .startSentryPlugin(this)
        } catch (e: Exception) {
            Timber.e(e, "Failed to initialize telemetry plugin")
        }
    }

    /**
     * Initialize static components (native libraries, etc.)
     */
    private fun initializeStatics() {
        Timber.d("Initializing static components")

        // Own try: if something created the main shell first, setDefaultBuilder throws, and that
        // must not skip the hidden-API exemptions and libadb below.
        try {
            Shell.setDefaultBuilder(
                Shell.Builder
                    .create()
                    .setFlags(Shell.FLAG_REDIRECT_STDERR)
                    .setTimeout(20),
            )
        } catch (e: IllegalStateException) {
            Timber.w(e, "Default shell builder not set")
        }

        if (Build.VERSION.SDK_INT >= 28) {
            HiddenApiBypass.setHiddenApiExemptions("")
        }

        if (atLeast30) {
            try {
                System.loadLibrary("adb")
                isAdbNativeAvailable = true
                Timber.d("Native library 'adb' loaded successfully")
            } catch (e: UnsatisfiedLinkError) {
                // Log and report but do NOT rethrow — ADB pairing features degrade gracefully.
                // Common causes: SELinux policy on vendor ROMs, missing system dependency.
                Timber.e(e, "libadb.so failed to load — ADB pairing features disabled")
                Telemetry.captureException(RuntimeException("libadb.so failed to load: ${e.message}", e))
            }
        }
    }

    /**
     * Keeps AppIconCache honest: trims it under memory pressure (it's sized to 1/4 of max heap
     * and never shrinks on its own otherwise) and drops entries for apps that update/uninstall
     * so a changed icon doesn't keep showing the stale cached one.
     */
    private fun registerIconCacheMaintenance() {
        registerComponentCallbacks(
            object : android.content.ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    af.shizuku.manager.utils.AppIconCache
                        .trimMemory(level)
                }

                override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}

                @Deprecated("Deprecated in Java", ReplaceWith("onTrimMemory"))
                override fun onLowMemory() {
                    af.shizuku.manager.utils.AppIconCache
                        .trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
                }
            },
        )

        val packageChangeReceiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    val packageName = intent.data?.schemeSpecificPart ?: return
                    af.shizuku.manager.utils.AppIconCache
                        .invalidate(packageName)
                }
            }
        val filter =
            android.content.IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
        // Never unregistered — this is an Application-scoped singleton, same lifetime as the process.
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            packageChangeReceiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /**
     * Initialize settings and managers
     */
    private fun initializeManagers() {
        // Legacy rish clients (MT Manager and other prebuilt rikka/rish loaders) ask for the
        // binder with a broadcast and only wait a few hundred milliseconds for the shell socket.
        // Keep the manager process alive while the server runs so that broadcast is always
        // answered quickly, even when an OEM freezer would otherwise freeze this process.
        // See docs/MT_COMPAT.md.
        appScope.launch {
            ShizukuStateMachine
                .asFlow()
                .distinctUntilChanged()
                .collect {
                    af.shizuku.manager.service.LegacyRishKeepAliveService
                        .sync(this@ShizukuApplication)
                }
        }
        // Apply the settings switch live, not only on the next state change.
        keepAlivePrefsListener =
            SharedPreferences
                .OnSharedPreferenceChangeListener { _, key ->
                    if (key == ShizukuSettings.Keys.KEY_LEGACY_RISH_KEEPALIVE) {
                        af.shizuku.manager.service.LegacyRishKeepAliveService
                            .sync(this)
                    }
                }.also { ShizukuSettings.getPreferences()?.registerOnSharedPreferenceChangeListener(it) }
        // A start refused in the background is retried once the app is in the foreground, where
        // foreground service starts are always allowed.
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    startedActivities.incrementAndGet()
                    if (!af.shizuku.manager.service.LegacyRishKeepAliveService
                            .isRunning()
                    ) {
                        af.shizuku.manager.service.LegacyRishKeepAliveService
                            .sync(this@ShizukuApplication)
                    }
                }

                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: Bundle?,
                ) = Unit

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    startedActivities.updateAndGet { (it - 1).coerceAtLeast(0) }
                    af.shizuku.manager.utils.SettingsBackupManager
                        .requestAutoBackup(this@ShizukuApplication)
                }

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )

        ActivityLogManager.initialize(this, ActivityLogSettingsImpl())
        af.shizuku.manager.database.ScriptSnippetManager
            .initialize(this)
        af.shizuku.manager.plugin.PlusFeatureRegistry
            .register(af.shizuku.manager.scripting.ScriptingFeatureModule)
        af.shizuku.manager.plugin.PlusFeatureRegistry
            .register(af.shizuku.manager.plugin.modules.AiCoreModule)
        af.shizuku.manager.plugin.PlusFeatureRegistry
            .register(af.shizuku.manager.plugin.modules.DhizukuModule)
        af.shizuku.manager.plugin.PlusFeatureRegistry
            .register(af.shizuku.manager.plugin.modules.ApkScanModule)

        // Auto-run snippets start from ShizukuStateMachine's RUNNING transition, which knows the trigger.

        // Redeploy the SU bridge dex whenever the server comes up, not just on app self-update
        // (#423 fix, `9dba4bd3`, only covered ACTION_MY_PACKAGE_REPLACED). If the server wasn't
        // running yet at that point, deployBridgeToTmp() silently no-ops with nothing to retry
        // it later — common on devices where an OEM freezer (Xiaomi/HyperOS, Samsung "Sleeping
        // apps") or a dropped wireless-ADB session delays the server past that moment. Cheap and
        // idempotent to just redeploy on every RUNNING transition.
        // Sync the SU bridge when the server starts. If enabled, ensure the latest bridge is deployed.
        // If disabled, ensure any stale /data/local/tmp/su binaries are cleaned up to prevent Google Wallet
        // and Play Integrity security failures.
        appScope.launch {
            ShizukuStateMachine
                .asFlow()
                .distinctUntilChanged()
                .filter { it == ShizukuStateMachine.State.RUNNING }
                .collect {
                    try {
                        if (ShizukuSettings.isSuBridgeEnabled()) {
                            af.shizuku.manager.database.RootCompatHelper
                                .deployBridgeToTmp(this@ShizukuApplication)
                        } else {
                            if (af.shizuku.manager.database.RootCompatHelper
                                    .isBridgePresentInTmp()
                            ) {
                                af.shizuku.manager.database.RootCompatHelper
                                    .cleanupBridgeFromTmp(this@ShizukuApplication)
                            }
                        }
                    } catch (e: Exception) {
                        Timber.tag("ShizukuApplication").w(e, "SU bridge sync on service start failed")
                    }

                    // Auto-apply TCP mode, On-Device ADB TCP, and Local ADB Proxy without
                    // requiring manual re-toggle (shared with BootCompleteReceiver, which calls
                    // this directly for the root-only path that never reaches RUNNING here).
                    af.shizuku.manager.service.AdbProxyService
                        .reapplyPersistedTcpSettings(this@ShizukuApplication)
                }
        }
        AppContextManager.initialize(AppContextSettingsImpl(applicationContext))
        ShizukuSettings.clearLegacyEnhancementPrefs()
        LocaleDelegate.defaultLocale = ShizukuSettings.getLocale()

        // #429: one-time migration — push the legacy custom locale into AppCompat's
        // own per-app-language store so AppCompatDelegate.getApplicationLocales()
        // becomes authoritative going forward (system Settings > App Info > Language
        // integration on API 33+; AppLocalesStorageHelper-backed persistence below
        // it). AppActivity.attachBaseContext() re-syncs LocaleDelegate.defaultLocale
        // from AppCompatDelegate on every activity creation once this flag is set,
        // so AppCompatDelegate genuinely becomes the source of truth, not just a
        // parallel/secondary write MaterialActivity ignores. Runs exactly once, ever.
        if (!ShizukuSettings.hasMigratedToAppCompatLocales()) {
            val tag = ShizukuSettings.getRawLanguageTag() // KEY_LANGUAGE pref, may be null/"SYSTEM"
            if (!tag.isNullOrEmpty() && tag != "SYSTEM") {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
            }
            ShizukuSettings.setMigratedToAppCompatLocales()
        }

        // "Start on boot" is a plain preference now and the boot receiver always stays enabled; this
        // stores the old disabled-receiver state as the preference, then re-enables the receiver.
        ShizukuSettings.migrateStartOnBootToPreferenceIfNeeded(this)
        // Before any activity themes itself: Rounded edges / card corner styles -> Corner rounding.
        ShizukuSettings.migrateCornerSettingsIfNeeded()
        // Before the first Plus feature sync sends the firewall state to the server.
        ShizukuSettings.migrateFirewallAutomationIfNeeded()
        ShizukuSettings.migrateInDevelopmentFeaturesOffIfNeeded()
        af.shizuku.manager.utils.ShizukuIssues
            .deleteRetiredChannels(this)

        AppCompatDelegate.setDefaultNightMode(ShizukuSettings.getNightMode())

        // Initialize Starter with context
        af.shizuku.manager.starter.Starter
            .initialize(this)

        if (ShizukuSettings.getWatchdog()) {
            WatchdogService.start(this)
            val userManagerWatchdog = getSystemService(Context.USER_SERVICE) as? UserManager
            if (userManagerWatchdog == null || userManagerWatchdog.isUserUnlocked) {
                try {
                    af.shizuku.manager.worker.WatchdogWorker
                        .schedule(this)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to schedule WatchdogWorker in direct boot")
                }
                af.shizuku.manager.receiver.WatchdogAlarmReceiver
                    .schedule(this)
            }
        }

        // AutomationService (#435) now runs real rules - NetworkFirewallRule (trusted-network ->
        // Binder Firewall) and AppAutoHideRule (per-app ShadowBinder auto-hide) - but only if the
        // user has actually configured a trusted network or an auto-hide package in Settings.
        // It used to start unconditionally for every user regardless, showing a permanent "Network
        // monitor" notification and running a battery-costing 2-second UsageStatsManager
        // foreground-app poll for two rules that, at the time, were non-functional placeholders
        // that could never match real data. Registering rules is cheap and always safe; actually
        // starting the service (and its notification/polling) is gated on real configuration so a
        // user who never touches either list sees nothing. Editing the lists later starts or stops
        // it (TrustedNetworksSheet, the auto-hide picker).
        af.shizuku.manager.automation
            .registerDefaultRules()
        if (ShizukuSettings.isAnyAutomationConfigured()) {
            af.shizuku.manager.automation.AutomationService
                .startIfNeeded(this)
        }

        Shizuku.addLogListener { appName, packageName, action ->
            val resolvedName =
                if (appName.isBlank() && packageName.isNotBlank()) {
                    try {
                        val pm = packageManager
                        val ai = pm.getApplicationInfo(packageName, 0)
                        pm.getApplicationLabel(ai).toString()
                    } catch (_: Exception) {
                        packageName
                    }
                } else {
                    appName
                }
            ActivityLogManager.log(resolvedName, packageName, action)
        }

        Shizuku.addSentryEventListener { eventJson ->
            try {
                val jsonObject = org.json.JSONObject(eventJson)
                val levelStr = jsonObject.optString("level", "error")
                val tag = jsonObject.optString("tag", "ShizukuPlus")
                // Server records can carry other apps' command lines, package names, paths and
                // tokens; only a redacted form reaches crash reports.
                val message = redactServerEventMessage(jsonObject.optString("message", ""))

                // Guard against a single device's hot-looping error from draining the shared
                // quota by itself: skip re-sending the exact same tag+message within the
                // dedup window instead of forwarding every single repeated occurrence.
                if (!af.shizuku.manager.utils.SentryEventDeduper
                        .shouldSend(tag, message)
                ) {
                    return@addSentryEventListener
                }

                val telemetryLevel =
                    when (levelStr.uppercase()) {
                        "INFO" -> TelemetryLevel.INFO
                        "WARN", "WARNING" -> TelemetryLevel.WARNING
                        "ERROR" -> TelemetryLevel.ERROR
                        "FATAL" -> TelemetryLevel.FATAL
                        "DEBUG" -> TelemetryLevel.DEBUG
                        else -> TelemetryLevel.ERROR
                    }

                // Server warnings (binder send failed, setprop refused, kill-and-retry) were ~75% of
                // the error quota and are expected conditions. Keep them as breadcrumbs so they
                // still show up as context on the next real error.
                if (telemetryLevel == TelemetryLevel.WARNING ||
                    telemetryLevel == TelemetryLevel.INFO ||
                    telemetryLevel == TelemetryLevel.DEBUG
                ) {
                    Telemetry.addBreadcrumb("[$tag] $message", "server", telemetryLevel)
                    return@addSentryEventListener
                }

                val stacktrace =
                    jsonObject.optString("stacktrace").takeIf { it.isNotBlank() }?.let {
                        redactServerStackTrace(it)
                    }
                Telemetry.captureServerEvent(
                    tag = tag,
                    message = message,
                    level = telemetryLevel,
                    stacktrace = stacktrace,
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to parse and dispatch server Sentry event: $eventJson")
            }
        }

        val userManager = getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager == null || userManager.isUserUnlocked) {
            try {
                RemoteDbSyncWorker.schedule(this)
            } catch (e: Exception) {
                Timber.e(e, "Failed to schedule RemoteDbSyncWorker")
            }
            runCatching {
                af.shizuku.manager.worker.UpdateCheckWorker
                    .schedule(this)
            }.onFailure { Timber.e(it, "Failed to schedule UpdateCheckWorker") }
        } else {
            Timber.w("Direct Boot mode: skipping RemoteDbSyncWorker scheduling")
        }
    }

    override fun onCreate() {
        ThemeDelegateManager.setDelegate(ThemeDelegateImpl())
        super.onCreate()

        // The processes that run a Dhizuku client's user service need none of the start-up work
        // below. Like Dhizuku's, they are free to use hidden APIs.
        if (af.shizuku.manager.dhizuku.DhizukuUserServiceHost
                .isHostProcess()
        ) {
            if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.setHiddenApiExemptions("")
            return
        }

        // First, before the start-up code below writes any of the keys an earlier build leaves
        // behind (the seen version, the one-time migrations) and before anything reads the
        // Watchdog setting: tells a new install (Watchdog on at its first server start) from an
        // update (keeps the off an absent setting meant). See decideWatchdogDefaultIfNeeded().
        ShizukuSettings.decideWatchdogDefaultIfNeeded(this)
        ShizukuSettings.seedDerivedDefaults()
        ShizukuSettings.decideSecurityDefaultsIfNeeded(this)
        ShizukuSettings.clearSeededCustomAppNameOnce()

        // 0. Initialize Timber
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        // Prewarm root check on a background thread early to avoid main thread delays/ANRs
        af.shizuku.manager.utils.EnvironmentUtils
            .prewarmAsync()

        // Optional floating navigation bar (#498); attaches itself to top-level screens when enabled.
        af.shizuku.manager.widget.FloatingNavBar
            .install(this)

        // 1. Run security check
        if (af.shizuku.manager.security.SecurityGuard
                .isTampered()
        ) {
            Timber.e("Security violation: Environment tampered!")
            // Optionally: crash or notify user
        }

        // Clear the Sentry quota flag only when the app version advances, not on every cold start.
        // Resetting unconditionally would silently re-enable Sentry for a user who hit the quota.
        val currentCode =
            try {
                packageManager.getPackageInfo(packageName, 0).versionCode
            } catch (_: Exception) {
                0
            }
        if (currentCode > ShizukuSettings.getLastSeenVersion()) {
            ShizukuSettings.setSentryLimitReached(false)
            ShizukuSettings.setLastSeenVersion(currentCode)
        }

        // 2. Initialize optional telemetry plugin if installed & enabled by user
        initializeTelemetryPlugin()

        // 2. Register persistent crash handler
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(
            af.shizuku.manager.utils
                .CrashHandler(this, defaultHandler),
        )

        // 3. Initialize Mavericks and Koin
        Mavericks.initialize(this)
        startKoin {
            if (BuildConfig.DEBUG) androidLogger()
            androidContext(this@ShizukuApplication)
            modules(appModule)
        }

        // 2. Initialize static components FIRST to ensure HiddenApiBypass is active
        try {
            initializeStatics()
        } catch (e: Throwable) {
            Timber.e(e, "Failed to initialize static components")
            if (e is Error) throw e
        }

        // 3. Add breadcrumb for start
        Telemetry.addBreadcrumb("App started: ${BuildConfig.VERSION_NAME}")

        // 4. Strict mode for debugging (DEBUG only)
        // Note: penaltyFlashScreen() intentionally removed to prevent red screen flashing
        // during main-thread disk reads / preference inflation.
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy
                    .Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
            android.os.StrictMode.setVmPolicy(
                android.os.StrictMode.VmPolicy
                    .Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
        }

        registerIconCacheMaintenance()

        // 5. Initialize settings and managers
        try {
            initializeManagers()
            initPeerSettingsSync()
            if (ShizukuSettings.isAdbProxyEnabled()) {
                startService(Intent(this, af.shizuku.manager.service.AdbProxyService::class.java))
            }
        } catch (e: Throwable) {
            Timber.e(e, "Failed to initialize managers")
            Telemetry.captureException(e)
            if (e is Error) throw e
        }

        // 6. Update state machine
        try {
            ShizukuStateMachine.update()
        } catch (e: Exception) {
            Timber.e(e, "Failed to update state machine")
            Telemetry.captureException(e)
        }

        // Retry the startup connection when Wi-Fi returns (opt-in via start on boot). Registered
        // only now: its callback fires straight away, and a start from it needs the shell builder,
        // Starter and the first state update in place.
        af.shizuku.manager.utils.ReconnectTrigger
            .install(this)
        // Network-aware TCP protection (#518): registers a callback only when enabled. Same reason:
        // its callback can close the port, which moves the state machine.
        af.shizuku.manager.utils.TcpNetworkGuard
            .sync(this)

        Timber.d("Shizuku+ ${BuildConfig.VERSION_NAME} initialization complete")
        Telemetry.addBreadcrumb("App initialization complete")
    }

    private fun initPeerSettingsSync() {
        val prefs = ShizukuSettings.getPreferences() ?: return
        peerSyncPrefsListener =
            SharedPreferences
                .OnSharedPreferenceChangeListener { _, key ->
                    if (key != null &&
                        key != ShizukuSettings.Keys.KEY_SETTINGS_LAST_MODIFIED &&
                        key != ShizukuSettings.Keys.KEY_PEER_INITIAL_IMPORT_DONE &&
                        key != ShizukuSettings.Keys.KEY_AUTO_SYNC_PEER_SETTINGS
                    ) {
                        af.shizuku.manager.settings.SettingsShareManager
                            .markSettingsModified()
                        af.shizuku.manager.utils.SettingsBackupManager
                            .requestAutoBackup(this@ShizukuApplication)
                        if (af.shizuku.manager.settings.SettingsShareManager
                                .isAutoSyncEnabled() &&
                            af.shizuku.manager.settings.SettingsShareManager
                                .isPeerInstalled(this)
                        ) {
                            appScope.launch {
                                af.shizuku.manager.settings.SettingsShareManager
                                    .exportToPeer(this@ShizukuApplication)
                            }
                        }
                    }
                }.also { prefs.registerOnSharedPreferenceChangeListener(it) }

        // On startup: check for initial import or auto-sync and persist current settings backup
        appScope.launch {
            try {
                // Past onboarding this install has its own settings: keep its reinstall copy
                // current even if no screen is opened, and once remove the copies older builds
                // left in app storage and public Downloads (they held API keys).
                if (ShizukuSettings.isOnboardingSeen() &&
                    !af.shizuku.manager.utils.SettingsBackupManager
                        .isRestoreChecked()
                ) {
                    af.shizuku.manager.utils.SettingsBackupManager
                        .markRestoreChecked()
                    af.shizuku.manager.update.UpdateInstaller
                        .deleteAllBackupCopies(this@ShizukuApplication)
                }
                af.shizuku.manager.utils.SettingsBackupManager
                    .saveAutoBackup(this@ShizukuApplication)
                af.shizuku.manager.settings.SettingsShareManager
                    .checkAndPerformAutoSync(this@ShizukuApplication)
                // Downloaded update APKs were never removed after installing (~16 MB each).
                af.shizuku.manager.update
                    .UpdateManager(this@ShizukuApplication)
                    .cleanup()
            } catch (e: Exception) {
                Timber.tag("ShizukuApplication").w(e, "Peer settings initial auto-sync or backup failed")
            }
        }
    }
}

/**
 * What of a server log record may go into a crash report: the description before the first ": ",
 * then the details with package names, paths, key=value pairs and bearer tokens replaced, cut to
 * a short length. The server logs blocked commands, caller packages and binder descriptors at
 * WARN and above, and those were forwarded verbatim.
 */
internal fun redactServerEventMessage(message: String): String {
    val split = message.indexOf(": ")
    val head = if (split >= 0) message.substring(0, split) else message
    val tail = if (split >= 0) message.substring(split + 2) else ""

    fun redact(text: String) =
        text
            .replace(Regex("""(?i)bearer\s+\S+"""), "<token>")
            .replace(Regex("""\b[\w.-]+=\S+"""), "<redacted>")
            .replace(Regex("""(?<![\w])/[^\s,;)]+"""), "<path>")
            .replace(Regex("""\b[a-zA-Z][\w]*(\.[a-zA-Z_][\w]*){2,}\b"""), "<pkg>")
    val details = redact(tail).take(80)
    val redactedHead = redact(head).take(120)
    return if (details.isEmpty()) redactedHead else "$redactedHead: $details"
}

/**
 * A server stack trace for a crash report: frames stay (they name server and framework code
 * only), each exception keeps its class and its message goes through [redactServerEventMessage].
 */
internal fun redactServerStackTrace(trace: String): String =
    trace
        .lineSequence()
        .take(60)
        .map { line ->
            val t = line.trim()
            if (t.startsWith("at ") || t.startsWith("...")) return@map line
            val m = Regex("""^(Caused by: |Suppressed: )?([\w.$]+)(?:: (.*))?$""").find(t) ?: return@map "<line>"
            val (prefix, type, msg) = m.destructured
            if (msg.isEmpty()) "$prefix$type" else "$prefix$type: ${redactServerEventMessage(msg)}"
        }.joinToString("\n")
