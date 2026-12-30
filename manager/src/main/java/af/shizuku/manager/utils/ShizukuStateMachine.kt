package af.shizuku.manager.utils

import af.shizuku.manager.BuildConfig
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.telemetry.Telemetry
import af.shizuku.telemetry.TelemetryLevel
import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object ShizukuStateMachine {
    enum class State { STARTING, RUNNING, STOPPING, STOPPED, CRASHED }

    // Seeded from the last persisted settled state (see the persistence hook in transition()),
    // not a hardcoded STOPPED - a freshly cold-started process (e.g. WatchdogAlarmReceiver reviving
    // the app after an OEM freezer killed it, #417) otherwise has no way to tell "the server was
    // RUNNING when this process died" apart from "the user deliberately stopped it": both would
    // read as the in-memory default, and update() below would silently report STOPPED for an actual
    // crash, so the watchdog's CRASHED-triggered restart would never fire for exactly the case it
    // exists to handle.
    private var state = AtomicReference<State>(loadPersistedSettledState())
    private val listeners = CopyOnWriteArrayList<Registration>()

    /**
     * A state listener. Transitions happen on whatever thread makes them (AdbStarter, the start
     * worker, binder callbacks), so a listener that touches views is called on the main thread
     * ([onMainThread]); only thread-safe ones (asFlow's trySend) are called inline.
     */
    private class Registration(
        val listener: (State) -> Unit,
        val onMainThread: Boolean,
    )

    /** When a drop was last observed, so the next RUNNING can report how long the gap was. Before init, like [delivery]. */
    private val lastDropAtMs =
        java.util.concurrent.atomic
            .AtomicLong(0L)

    // Main-thread deliveries posted but not yet run. While any are queued, a transition made on the
    // main thread queues behind them instead of running inline, so listeners see states in order.
    private val queuedMainDeliveries = AtomicInteger(0)

    // Resolve the main-thread registrations at dispatch time so removed listeners stay removed.
    private val mainDelivery =
        StateDelivery(
            Iterable {
                listeners
                    .asSequence()
                    .filter { it.onMainThread }
                    .map { it.listener }
                    .iterator()
            },
            { state.get() },
        ) { e, s -> Timber.tag("ShizukuStateMachine").e(e, "State listener failed on %s", s) }
    private val startingTimestamp =
        java.util.concurrent.atomic
            .AtomicLong(0L)
    private const val STARTING_TIMEOUT_MS = 90_000L
    private val stoppingTimestamp =
        java.util.concurrent.atomic
            .AtomicLong(0L)

    // A stop whose binder never reported death (no binder held by this process, exit() that
    // threw) used to stay STOPPING for good.
    private const val STOPPING_TIMEOUT_MS = 15_000L
    private const val COLD_START_GRACE_MS = 2_500L

    @Volatile
    private var processStartElapsedMs = android.os.SystemClock.elapsedRealtime()
    private val binderReceivedThisProcess = AtomicBoolean(false)
    private val coldStartRecheckScheduled = AtomicBoolean(false)

    /** A start of ours that has not yet produced a new server; [binder] is the one present when it began. */
    private class PendingStart(
        val binder: IBinder?,
    )

    private val pendingStart = AtomicReference<PendingStart?>(null)

    // One exemption check runs at a time in this process: two RUNNING transitions close together
    // (a crash right after the first start, then a quick restart) each launch a coroutine that could
    // read the pending flag before the other clears it. Claiming here keeps the post to one.
    private val exemptionCheckRunning = AtomicBoolean(false)

    /**
     * Tests only: signalled when the post-RUNNING coroutine (Device Hardening, privilege grant,
     * and the new-install battery-exemption check) has finished, so a scenario can wait for it.
     */
    @Volatile
    @androidx.annotation.VisibleForTesting
    var postRunningLatchForTesting: CountDownLatch? = null

    /** Tests only: what a new process would start from (the persisted settled state). */
    internal fun resetForTesting() {
        state.set(loadPersistedSettledState())
        mainDelivery.resetForTesting()
        startingTimestamp.set(0L)
        stoppingTimestamp.set(0L)
        processStartElapsedMs = -COLD_START_GRACE_MS * 2
        binderReceivedThisProcess.set(false)
        coldStartRecheckScheduled.set(false)
        pendingStart.set(null)
        postRunningLatchForTesting = null
        exemptionCheckRunning.set(false)
        BatteryOptimizationGuard.resetForTesting()
        VendorBatteryRestrictions.resetForTesting()
    }

    private fun loadPersistedSettledState(): State =
        try {
            when (ShizukuSettings.getLastSettledState()) {
                State.RUNNING.name -> State.RUNNING
                State.CRASHED.name -> State.CRASHED
                else -> State.STOPPED
            }
        } catch (_: Exception) {
            State.STOPPED
        }

    init {
        Shizuku.addBinderReceivedListenerSticky(
            Shizuku.OnBinderReceivedListener {
                Telemetry.addBreadcrumb(
                    message = "Binder received - service is now RUNNING",
                    category = "shizuku.service",
                )
                // A live binder does not say this manager's ADB key was accepted (the server may
                // have been started as root, from a computer, or before the key was revoked), so
                // the unanswered marker stays: it is cleared where adbd accepts the key
                // (AdbClient) and by explicit starts. Its notice is hidden while a server runs;
                // the start notification follows this state machine's flow, so it comes back
                // when the server stops.
                binderReceivedThisProcess.set(true)
                serverRejectsManager = false
                serverBuild = ServerBuild.Unknown
                set(State.RUNNING)
                // The state may already have been RUNNING (update() saw the binder first), in
                // which case the transition above recorded nothing: note the new server here too.
                recordIfNewServer()
                // Push the user's Plus feature flags as soon as the binder arrives - in the
                // background too (watchdog, boot), not only when Home is open - so the server never
                // runs with defaults the user changed.
                af.shizuku.manager.ShizukuSettings
                    .syncAllPlusFeaturesToServer()
                // Undo a "setup not complete" left behind by an owner activation that was killed
                // half way (OwnerActivation).
                runCatching { ShizukuApplication.appContext }.getOrNull()?.let { ctx ->
                    Thread {
                        af.shizuku.manager.admin.OwnerActivation
                            .recoverStuckSetup(ctx)
                    }.start()
                }
            },
        )
        Shizuku.addBinderDeadListener(
            Shizuku.OnBinderDeadListener {
                Telemetry.addBreadcrumb(
                    message = "Binder dead - service connection lost",
                    category = "shizuku.service",
                    level = TelemetryLevel.WARNING,
                )
                setDead()
            },
        )
    }

    fun get(): State = state.get()

    private fun transition(transform: (State) -> State) {
        transitionAndGet(transform)
    }

    /** [transition], returning the state it produced. */
    private fun transitionAndGet(transform: (State) -> State): State {
        // Capture the value our own CAS produced: a separate state.get() after getAndUpdate can
        // observe a concurrent transition's later write, making oldState == newState and silently
        // skipping listener/broadcast side effects for a transition that did occur.
        var computed: State? = null
        val oldState = state.getAndUpdate { current -> transform(current).also { computed = it } }
        val newState = computed ?: error("getAndUpdate lambda must always execute synchronously")
        if (oldState != newState) {
            Timber.tag("ShizukuStateMachine").d(newState.toString())
            logConnectionTransition(oldState, newState)

            if (newState == State.STOPPING) stoppingTimestamp.set(System.currentTimeMillis())
            // Running again, however it was started: a stop the user made earlier no longer
            // stands (root and other non-ADB starts never cleared it, so Watchdog and reconnect
            // would have kept treating Shizuku+ as stopped on purpose).
            if (newState == State.RUNNING) {
                runCatching { UserStopFlag.clear() }
                runCatching {
                    af.shizuku.manager.doctor.StartFailureLog
                        .clear()
                }
            }

            // Which app build started the running server is recorded when a start succeeds, not
            // when it begins. All deliberate start paths (AdbStarter, ShizukuReceiverStarter, tile,
            // StarterActivity) funnel through STARTING, which notes the server binder present then;
            // the build is recorded once RUNNING is reached with a different binder, that is, a new
            // server. Recording at STARTING marked a server left over from a pre-update build as
            // current when the restart failed and update() settled back onto it, so
            // isServerVersionSkewed() never fired in exactly the case it exists for.
            if (newState == State.STARTING) {
                startingTimestamp.set(System.currentTimeMillis())
                pendingStart.set(PendingStart(currentBinder()))
            }
            if (newState == State.RUNNING) {
                recordIfNewServer()
                applyWatchdogDefault()
            }

            // After the bookkeeping above: a RUNNING listener (HomeActivity's version-skew check)
            // must see the build this start recorded, or it offers a "restart" that stops the new
            // server. Each listener is isolated: one that throws must not abort the side effects
            // below (the persisted state, the STATE_CHANGED broadcast) or the caller's start.
            deliver(newState)

            if (newState == State.RUNNING || newState == State.STOPPED || newState == State.CRASHED) {
                try {
                    val context = ShizukuApplication.appContext
                    af.shizuku.manager.automation.AutomationEngine.dispatchEvent(
                        af.shizuku.manager.automation
                            .ShizukuStateEvent(newState == State.RUNNING),
                        context,
                    )
                } catch (e: Exception) {
                    Timber.tag("ShizukuStateMachine").w(e, "Failed to dispatch automation event")
                }

                if (newState == State.RUNNING) {
                    try {
                        val context = ShizukuApplication.appContext
                        af.shizuku.manager.service.WatchdogService
                            .dismissCrashNotification(context)
                        af.shizuku.manager.worker.AdbStartWorker
                            .dismissNotifications(context)
                        ShizukuIssues.clearStartProblems(context)
                        val nm = context.getSystemService(android.app.NotificationManager::class.java)
                        nm?.cancel(af.shizuku.manager.receiver.ShizukuReceiverStarter.NOTIFICATION_ID)
                        nm?.cancel(af.shizuku.manager.receiver.ShizukuReceiverStarter.FOREGROUND_NOTIFICATION_ID)
                        nm?.cancel(BackgroundNudge.NOTIFICATION_ID)
                        nm?.cancel(af.shizuku.manager.adb.AdbPairingService.NOTIFICATION_ID)
                    } catch (e: Exception) {
                        Timber.tag("ShizukuStateMachine").w(e, "Failed to cancel lingering notifications on RUNNING")
                    }
                    try {
                        val context = ShizukuApplication.appContext
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                try {
                                    if (ShizukuSettings.isDeviceHardeningEnabled()) {
                                        DeviceOptimizer.applyFixes(context)
                                    }
                                    SettingsHelper.autoGrantPrivileges(context)
                                    val trigger =
                                        if (oldState == State.CRASHED ||
                                            af.shizuku.manager.service.WatchdogService
                                                .isRunning()
                                        ) {
                                            "Watchdog / service start"
                                        } else {
                                            "service start"
                                        }
                                    af.shizuku.manager.database.ScriptSnippetManager
                                        .runAutoRunSnippets(trigger)
                                } catch (e: Exception) {
                                    Timber.tag("ShizukuStateMachine").e(e, "Failed to apply optimizations and privileges on RUNNING")
                                }
                                if (ShizukuSettings.isWatchdogExemptionPending() && exemptionCheckRunning.compareAndSet(false, true)) {
                                    try {
                                        if (!ShizukuSettings.getWatchdog()) {
                                            // The user turned the Watchdog off after the default; nothing to exempt.
                                            ShizukuSettings.clearWatchdogExemptionPending()
                                        } else {
                                            // The check runs on the main thread (not this IO dispatcher): the
                                            // scenario harness serves the system services it reads reliably
                                            // only from the main looper. It stays after the Device Hardening
                                            // pass above, which is what makes it observe the pass's effect.
                                            val settled =
                                                withContext(Dispatchers.Main) {
                                                    BatteryOptimizationGuard.ensureExemption(context)
                                                }
                                            if (settled) ShizukuSettings.clearWatchdogExemptionPending()
                                        }
                                    } catch (e: Exception) {
                                        Timber.tag("ShizukuStateMachine").e(e, "Failed to check the battery exemption for the new-install Watchdog")
                                    } finally {
                                        exemptionCheckRunning.set(false)
                                    }
                                }
                                if (ShizukuSettings.getWatchdog()) {
                                    try {
                                        // Vendor battery restrictions (Samsung, Xiaomi) are re-applied by the
                                        // vendor at any time, so unlike the one-shot #36 exemption check above this
                                        // runs at every start while the Watchdog is on. The shell work stays on this
                                        // IO dispatcher; the system-service reads inside switch to Main.
                                        VendorBatteryRestrictions.check(context)
                                    } catch (e: Exception) {
                                        Timber.tag("ShizukuStateMachine").e(e, "Failed to check vendor battery restrictions")
                                    }
                                }
                                runCatching { UsbModeGuard.check(context) }
                                    .onFailure { Timber.tag("ShizukuStateMachine").w(it, "Failed to check the default USB mode") }
                            } catch (e: Exception) {
                                Timber.tag("ShizukuStateMachine").e(e, "Failed to run the post-RUNNING work")
                            } finally {
                                postRunningLatchForTesting?.countDown()
                            }
                        }
                    } catch (e: Exception) {
                        Timber.tag("ShizukuStateMachine").w(e, "Failed to apply optimizations and privileges on RUNNING")
                    }
                }

                if (newState == State.CRASHED && oldState == State.RUNNING) {
                    runCatching { ShizukuIssues.onServerLost(ShizukuApplication.appContext) }
                }

                if ((newState == State.STOPPED || newState == State.CRASHED) && (oldState == State.RUNNING || oldState == State.STARTING)) {
                    try {
                        val context = ShizukuApplication.appContext
                        af.shizuku.manager.doctor.ServiceDoctor
                            .triggerAdaptiveAutoHealAsync(context)
                    } catch (e: Exception) {
                        Timber.tag("ShizukuStateMachine").w(e, "Failed to trigger adaptive auto-heal")
                    }
                }

                // A crash the Watchdog is about to repair keeps its port: closing it would turn the
                // restart into a prompt for the user.
                val shouldAutoClose =
                    ShizukuSettings.isAutoCloseTcpPortEnabled() &&
                        (
                            newState == State.STOPPED ||
                                (newState == State.CRASHED && !ShizukuSettings.isWatchdogAutoRestartEnabled())
                        )
                if (shouldAutoClose) {
                    try {
                        val context = ShizukuApplication.appContext
                        if (context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
                            // Close the ADB TCP listening port by disabling wireless debugging.
                            // This runs asynchronously so it doesn't block the state transition.
                            CoroutineScope(Dispatchers.IO).launch {
                                try {
                                    af.shizuku.manager.adb.AdbServerPin.putSetting(
                                        context,
                                        "adb_wifi_enabled",
                                        0,
                                    )
                                    Timber.tag("ShizukuStateMachine").i("auto-closed TCP port (disabled wireless debugging)")
                                } catch (e: Exception) {
                                    Timber.tag("ShizukuStateMachine").w(e, "Failed to auto-close TCP port")
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Timber.tag("ShizukuStateMachine").w(e, "Failed to initiate TCP auto-close on $newState")
                    }
                }

                // Persist so a future cold-started process (see loadPersistedSettledState() above)
                // can tell a crash from a deliberate stop instead of defaulting to "assume stopped".
                try {
                    ShizukuSettings.setLastSettledState(newState.name)
                } catch (e: Exception) {
                    Timber.tag("ShizukuStateMachine").w(e, "Failed to persist settled state")
                }
            }

            // Broadcast state change for widgets and other receivers
            try {
                val context = ShizukuApplication.appContext
                val intent =
                    android.content.Intent("af.shizuku.manager.action.STATE_CHANGED").apply {
                        setPackage(context.packageName)
                    }
                context.sendBroadcast(intent)
            } catch (_: UninitializedPropertyAccessException) {
                Timber.tag("ShizukuStateMachine").w("Skipping broadcast: appContext not initialized yet")
            }
        }
        return newState
    }

    /**
     * A new install's Watchdog default turns on with its first server, so that until a server has
     * run the watchdog starts nothing and shows nothing (see ShizukuSettings.decideWatchdogDefault).
     */
    private fun applyWatchdogDefault() {
        try {
            val context = ShizukuApplication.appContext
            if (ShizukuSettings.applyWatchdogDefaultOnFirstRun(context)) {
                ManagerActivityLog.log(context, "Watchdog: turned on with the first server start (the default for a new install)")
            }
        } catch (e: Exception) {
            Timber.tag("ShizukuStateMachine").w(e, "Failed to apply the new-install Watchdog default")
        }
    }

    fun set(newState: State) = transition { newState }

    fun setDead() =
        transition {
            when (it) {
                State.RUNNING -> State.CRASHED
                State.STOPPING -> {
                    try {
                        val context = ShizukuApplication.appContext
                        val permissionGranted = context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
                        val shouldDisableUsbDebugging = permissionGranted && ShizukuSettings.getAutoDisableUsbDebugging()
                        if (shouldDisableUsbDebugging) {
                            af.shizuku.manager.adb.AdbServerPin
                                .putSetting(context, Settings.Global.ADB_ENABLED, 0)
                        }
                    } catch (_: UninitializedPropertyAccessException) {
                        Timber.tag("ShizukuStateMachine").w("Skipping USB debugging disable: appContext not initialized yet")
                    } catch (e: Exception) {
                        Timber.tag("ShizukuStateMachine").w(e, "Failed to disable USB debugging")
                    }
                    State.STOPPED
                }
                else -> it
            }
        }

    fun update(): State {
        val span = Telemetry.startSpan("ipc.shizuku", "pingBinder")
        val isAlive =
            try {
                Shizuku.pingBinder()
            } catch (_: Exception) {
                false
            } finally {
                span?.finish()
            }
        // Re-verify before calling a RUNNING server crashed, in case it attached between the
        // first ping and now. Done here, not in the transition below, which may run again.
        val verifiedAlive =
            !isAlive &&
                get() == State.RUNNING &&
                try {
                    Shizuku.pingBinder()
                } catch (_: Exception) {
                    false
                }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - processStartElapsedMs
        val inColdStartGrace = !binderReceivedThisProcess.get() && sinceProcessStart in 0L until COLD_START_GRACE_MS
        var needsColdStartRecheck = false

        // Decided against the state as it is at the moment of the change, not as it was read
        // before the ping: deciding first and then setting unconditionally let a stale read win
        // (a STOPPING the user just made went back to RUNNING, then CRASHED, and Watchdog
        // restarted the server they had stopped; or RUNNING went back to STARTING). The start
        // bookkeeping (the pending start's binder, the recorded build) lives in transitionAndGet,
        // so a RUNNING this check produces records a new server exactly as set(RUNNING) does.
        val result =
            transitionAndGet { current ->
                needsColdStartRecheck = false
                when {
                    // A stop is under way and the server hasn't gone yet: stay stopping.
                    isAlive && current == State.STOPPING -> State.STOPPING
                    isAlive -> State.RUNNING
                    current == State.STARTING -> {
                        // Break out of STARTING after 90 s so a failed start (server process died,
                        // ADB connection refused, etc.) never leaves the UI permanently locked.
                        val elapsed = System.currentTimeMillis() - startingTimestamp.get()
                        // A start waiting on adbd's authorisation dialog is still in progress;
                        // calling it STOPPED would invite a second start, and with it a second dialog.
                        if (elapsed > STARTING_TIMEOUT_MS &&
                            !af.shizuku.manager.adb.AdbAuthWait
                                .isWaiting()
                        ) {
                            State.STOPPED
                        } else {
                            State.STARTING
                        }
                    }
                    current == State.STOPPING -> {
                        val elapsed = System.currentTimeMillis() - stoppingTimestamp.get()
                        if (elapsed > STOPPING_TIMEOUT_MS) State.STOPPED else State.STOPPING
                    }
                    current == State.CRASHED -> State.CRASHED
                    // Was RUNNING (or, thanks to loadPersistedSettledState(), a freshly cold-started
                    // process that persisted RUNNING before it died) and the binder isn't
                    // answering: that's a crash, not a stop. Previously fell into the
                    // `else -> STOPPED` branch below, which WatchdogService's flow collector (only
                    // listens for CRASHED) silently ignores - the watchdog's external re-arm (#417)
                    // never restarted anything because every unexpected death got misreported as
                    // an intentional stop.
                    current == State.RUNNING ->
                        when {
                            verifiedAlive -> State.RUNNING
                            inColdStartGrace -> {
                                needsColdStartRecheck = true
                                State.RUNNING
                            }
                            else -> State.CRASHED
                        }
                    else -> State.STOPPED
                }
            }
        if (verifiedAlive) binderReceivedThisProcess.set(true)
        if (needsColdStartRecheck) scheduleColdStartRecheck(COLD_START_GRACE_MS - sinceProcessStart + 50L)
        return result
    }

    private fun scheduleColdStartRecheck(delayMs: Long) {
        if (coldStartRecheckScheduled.compareAndSet(false, true)) {
            runCatching {
                Handler(Looper.getMainLooper()).postDelayed({
                    coldStartRecheckScheduled.set(false)
                    update()
                }, delayMs)
            }.onFailure {
                coldStartRecheckScheduled.set(false)
            }
        }
    }

    /**
     * Records connection-level transitions in the activity log (kept longer than ordinary entries):
     * a running server dying or being stopped, a start that never completed, and recovery. Fired
     * once per real state change, so repeated update() polling can't spam it.
     */
    private fun logConnectionTransition(
        old: State,
        new: State,
    ) {
        val message =
            when {
                old == State.RUNNING && new == State.CRASHED -> {
                    lastDropAtMs.set(System.currentTimeMillis())
                    DeactivationAdvisor.recordUnexpectedDrop()
                    "Connection: Shizuku service dropped unexpectedly (process or binder died)"
                }
                old == State.RUNNING && new == State.STOPPING -> {
                    lastDropAtMs.set(System.currentTimeMillis())
                    if (!UserStopFlag.isSet()) DeactivationAdvisor.recordUnexpectedDrop()
                    if (UserStopFlag.isSet()) "Connection: Shizuku service stopped by you" else "Connection: Shizuku service stopping"
                }
                old == State.RUNNING && new == State.STOPPED -> {
                    lastDropAtMs.set(System.currentTimeMillis())
                    if (!UserStopFlag.isSet()) DeactivationAdvisor.recordUnexpectedDrop()
                    "Connection: Shizuku service stopped"
                }
                old == State.STARTING && (new == State.STOPPED || new == State.CRASHED) ->
                    "Connection: start did not complete (${new.name.lowercase()})"
                new == State.RUNNING && lastDropAtMs.get() > 0L -> {
                    val seconds = (System.currentTimeMillis() - lastDropAtMs.getAndSet(0L)) / 1000
                    "Connection: restored after ${seconds}s"
                }
                else -> null
            } ?: return
        runCatching { ManagerActivityLog.log(ShizukuApplication.appContext, message) }
    }

    fun isRunning(): Boolean = get() == State.RUNNING

    /**
     * Set when the running server refused a manager-only call with "is not manager": it belongs to
     * another Shizuku app or an older build, so every privileged call fails while the UI says
     * connected. Cleared when a new binder arrives. Raising it calls [onServerRejectsManager] on the
     * main thread, since it flips after RUNNING was already announced.
     */
    @Volatile
    var serverRejectsManager = false
        set(value) {
            val raised = value && !field
            field = value
            if (raised) android.os.Handler(android.os.Looper.getMainLooper()).post { onServerRejectsManager?.invoke() }
        }

    @Volatile
    var onServerRejectsManager: (() -> Unit)? = null

    /** What the current server said its build is; reset when a new server connects. */
    @Volatile
    private var serverBuild: ServerBuild = ServerBuild.Unknown

    /** Asks the running server for its build. Call it off the main thread, before the checks below. */
    fun refreshServerBuild() {
        val binder = Shizuku.getBinder() ?: return
        val answer = ServerBuild.query(binder)
        // A server that connected meanwhile must not get the previous one's answer.
        if (Shizuku.getBinder() === binder) serverBuild = answer
    }

    /**
     * True when the running server is older than the installed app: the app was updated but the
     * server (a separate long-lived process) still runs the old code, which can silently break
     * connections for other apps until it restarts. Goes by what the server reports, so it is false
     * until [refreshServerBuild] has run. Also true when the server rejects this app as its manager
     * ([serverRejectsManager]).
     */
    fun isServerVersionSkewed(): Boolean {
        if (!isRunning()) return false
        return serverRejectsManager || serverBuild.isOlderThan(BuildConfig.VERSION_CODE)
    }

    /** True when the server itself reported an older build, so it may be restarted without asking. */
    fun mayRestartServerUnasked(): Boolean = isRunning() && serverBuild.mayRestartUnasked(BuildConfig.VERSION_CODE)
    private fun currentBinder(): IBinder? = runCatching { Shizuku.getBinder() }.getOrNull()

    /**
     * Records this build as the running server's starter when a start of ours is pending and the
     * server now answering is a new one (its binder differs from the one present when the start
     * began). A restart that failed over a live older server leaves the binder unchanged, so the
     * older build stays recorded and the skew stays visible. The pending start is kept until a new
     * server arrives, so a start that timed out to STOPPED is still recorded when it comes up late.
     */
    private fun recordIfNewServer() {
        val start = pendingStart.get() ?: return
        val binder = currentBinder() ?: return
        if (binder === start.binder) return
        if (!pendingStart.compareAndSet(start, null)) return
        try {
            ShizukuSettings.setServerStartedBuild(BuildConfig.VERSION_CODE)
        } catch (e: Exception) {
            Timber.tag("ShizukuStateMachine").w(e, "Failed to record server start build")
        }
    }

    fun isDead(): Boolean = (get() == State.STOPPED || get() == State.CRASHED)

    /**
     * Calls [listener] with the current state and on every transition, always on the main thread,
     * so it may touch views. Use [asFlow] to follow the state from another thread.
     */
    fun addListener(listener: (State) -> Unit) = addListener(listener, onMainThread = true)

    private fun addListener(
        listener: (State) -> Unit,
        onMainThread: Boolean,
    ) {
        listeners.add(Registration(listener, onMainThread))
        if (onMainThread) {
            runOnMainThread { if (listeners.any { it.listener === listener }) notify(listener, state.get()) }
        } else {
            notify(listener, state.get())
        }
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.removeAll { it.listener === listener }
    }

    // The flow's listener only hands the state to a channel, which is thread-safe, so it is called
    // inline: the watchdog and start-notification collectors do not wait on the main thread.
    fun asFlow(): Flow<State> =
        callbackFlow {
            val listener: (State) -> Unit = { trySend(it).isSuccess }
            addListener(listener, onMainThread = false)
            awaitClose { removeListener(listener) }
        }

    private fun deliver(newState: State) {
        listeners.forEach { if (!it.onMainThread) notify(it.listener, newState) }
        // Track the state even between screens. Otherwise the next screen can miss a
        // transition back to the last state delivered to the previous screen.
        runOnMainThread { mainDelivery.deliver(newState) }
    }

    private fun notify(
        listener: (State) -> Unit,
        newState: State,
    ) {
        try {
            listener(newState)
        } catch (e: Exception) {
            Timber.tag("ShizukuStateMachine").w(e, "State listener failed on $newState")
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        val main = runCatching { Looper.getMainLooper() }.getOrNull()
        if (main == null || (Looper.myLooper() == main && queuedMainDeliveries.get() == 0)) {
            block()
            return
        }
        queuedMainDeliveries.incrementAndGet()
        val posted =
            Handler(main).post {
                try {
                    block()
                } finally {
                    queuedMainDeliveries.decrementAndGet()
                }
            }
        if (!posted) queuedMainDeliveries.decrementAndGet()
    }
}
