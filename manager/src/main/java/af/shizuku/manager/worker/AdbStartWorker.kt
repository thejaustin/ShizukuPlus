package af.shizuku.manager.worker

import af.shizuku.manager.AppConstants.TAG
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbAuthPendingException
import af.shizuku.manager.adb.AdbAuthTimeoutException
import af.shizuku.manager.adb.AdbAuthWait
import af.shizuku.manager.adb.AdbMdns
import af.shizuku.manager.adb.AdbPortProber
import af.shizuku.manager.adb.AdbStarter
import af.shizuku.manager.adb.AdbdWatch
import af.shizuku.manager.adb.LocalNetworkConsent
import af.shizuku.manager.adb.LocalNetworkConsentNeededException
import af.shizuku.manager.adb.StartNotificationState
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import af.shizuku.manager.settings.BugReportDialogActivity
import af.shizuku.manager.starter.Starter
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.NetworkTrust
import af.shizuku.manager.utils.ShizukuIssues
import af.shizuku.manager.utils.ShizukuStateMachine
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeoutException

class AdbStartWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    /**
     * Locking and unlocking within seconds restarts adbd twice, and the second one kills the server
     * the first one's restart just launched. Start again as soon as that shows: waiting out the
     * timeout and WorkManager's backoff left the service down for 50 s, with Start refused as
     * "already starting" for the first 20.
     */
    private suspend fun startOverTcp(port: Int) {
        repeat(MAX_ADBD_RESTARTS) {
            val started =
                withContext(Dispatchers.IO) { AdbdWatch.open(port) }?.use { watch ->
                    try {
                        deployOverTcp(port)
                        withContext(Dispatchers.IO) { Starter.waitForBinder(serverLost = watch::isGone) }
                    } catch (e: IOException) {
                        // Not a lost connection to retry: that would raise a second dialog.
                        if (e is AdbAuthTimeoutException || e is AdbAuthPendingException) throw e
                        if (!withContext(Dispatchers.IO) { watch.isGone() }) throw e
                        false
                    }
                }
            if (started == true) return
            Timber.tag(TAG).i("startOverTcp: adbd restarted during the start, starting again")
            delay(ADBD_RESTART_WAIT_MS)
        }
        deployOverTcp(port)
        Starter.waitForBinder()
    }

    private suspend fun deployOverTcp(port: Int) =
        AdbStarter.startAdb(
            applicationContext,
            port,
            activityLogMessage = "Service started via direct TCP port $port (no Wi-Fi required)",
        )

    // Counted as start work for its whole run, so the tile never settles a start this worker is
    // still making (mDNS discovery, waiting for an unlock, the binder wait).
    override suspend fun doWork(): Result = AdbAuthWait.starts.track { attemptStart() }

    private suspend fun attemptStart(): Result {
        try {
            // Decide before publishing progress, so a start that stands down never shows itself
            // over the start that holds the dialog.
            if (AdbAuthWait.isWaiting()) {
                throw AdbAuthPendingException("another start is waiting for the adbd authorisation dialog to be answered")
            }
            // One dialog per boot or explicit start, enforced where every background connection
            // begins, so it also covers WorkManager's own re-runs and requests admitted long ago.
            // A request nobody made by hand (the watchdog, Home auto-reconnect, a Tasker trigger)
            // stops at any unanswered marker. An explicit one may pass a marker that was already
            // there when it was made (the user asked in spite of it) and keeps that right across
            // retries, but stops at a newer one: its own dialog, or a later one, went unanswered.
            // Read once: 0 means no marker.
            val unansweredAt = AdbAuthWait.unansweredStamp()
            if (unansweredAt != 0L &&
                (!inputData.getBoolean(KEY_EXPLICIT, false) || unansweredAt > inputData.getLong(KEY_REQUESTED_AT, 0L))
            ) {
                throw AdbAuthPendingException("the adbd authorisation dialog went unanswered; waiting for an explicit start")
            }
            timber.log.Timber.tag("AdbStartWorker").i(
                "doWork: runAttempt=%d, isAdbEnabled=%s, tcpMode=%s",
                runAttemptCount,
                EnvironmentUtils.isAdbEnabled(),
                ShizukuSettings.getTcpMode(),
            )
            // Progress travels with this request's WorkInfo, which the shared notification is
            // rendered from; the refresh makes sure this process (perhaps started just for this run)
            // is rendering it.
            setProgress(workDataOf(KEY_STEP to StartNotificationState.Step.STARTING.name))
            ShizukuReceiverStarter.refreshNotification(applicationContext)

            val cr = applicationContext.contentResolver

            // Give the system time to finish initializing after reboot before toggling ADB.
            // Samsung One UI firmware takes longer to stabilize — give it an extra 1.5 s on top
            // of the base 1.5 s delay to reduce the chance the firmware immediately resets
            // adb_wifi_enabled after our first write.
            if (runAttemptCount == 0) {
                if (!EnvironmentUtils.isAdbEnabled()) {
                    val baseDelay =
                        if (
                            Build.MANUFACTURER.equals("samsung", ignoreCase = true)
                        ) {
                            3000L
                        } else {
                            1500L
                        }
                    delay(baseDelay)
                }
            }

            if (NetworkTrust.mode() != NetworkTrust.MODE_OFF) {
                val assessment = NetworkTrust.assess(applicationContext)
                if (assessment.verdict == NetworkTrust.Verdict.UNTRUSTED) {
                    // If Shizuku is down, resolveSsid cannot query the shell for SSID.
                    // Do not deadlock startup when SSID is unresolvable unless it's explicitly an open network or captive portal.
                    if (!ShizukuStateMachine.isRunning() &&
                        assessment.reason == NetworkTrust.Reason.NOT_TRUSTED &&
                        assessment.ssid == null
                    ) {
                        Timber.tag(TAG).i("NetworkTrust: SSID unresolvable while Shizuku is down; proceeding with local startup")
                    } else {
                        throw SecurityException("Wireless debugging start blocked: current network is untrusted (${assessment.reason})")
                    }
                }
            }

            runCatching {
                // Ensure ADB authorization does not expire across connections, without overriding
                // user's manual USB debugging toggle in Developer Options (#656).
                Settings.Global.putLong(cr, "adb_allowed_connection_time", 0L)
            }

            // Fast path: if TCP mode is on and the port is already listening, connect directly —
            // no Wireless Debugging or Wi-Fi required. On boot, retry brief probe to allow adbd time to bind.
            if (ShizukuSettings.getTcpMode()) {
                val desiredPort = ShizukuSettings.getTcpPort().takeIf { it in 1..65535 } ?: 5555
                var portReady = false
                val timeouts = if (runAttemptCount == 0) intArrayOf(600, 1000, 1500) else intArrayOf(600)
                for (timeout in timeouts) {
                    if (AdbPortProber.isPortOpen(desiredPort, timeout)) {
                        portReady = true
                        break
                    }
                    delay(300)
                }
                if (portReady) {
                    startOverTcp(desiredPort)
                    return Result.success()
                }
            }

            val tcpPort = EnvironmentUtils.getAdbTcpPort()
            val savedPort = ShizukuSettings.getLastPort()
            val isWifiOk = !EnvironmentUtils.isWifiRequired() || ShizukuSettings.isForceStartWadbEnabled()

            // force_start_wadb fast-path: probe the default ADB TCP port when no port is already
            // known from the system. Handles devices (e.g. Vivo/FunTouchOS) that block mDNS
            // multicast — if adbd is already listening via persist.adb.tcp.port from a prior
            // session, we connect directly without going through mDNS discovery.
            if (ShizukuSettings.isForceStartWadbEnabled() && tcpPort <= 0 && savedPort <= 0) {
                val probePort = ShizukuSettings.getTcpPort().takeIf { it in 1..65535 } ?: 5555
                if (AdbPortProber.isPortOpen(probePort, 400)) {
                    AdbStarter.startAdb(
                        applicationContext,
                        probePort,
                        activityLogMessage = "Service started via force_start_wadb TCP probe on port $probePort",
                    )
                    Starter.waitForBinder()
                    return Result.success()
                }
            }

            val verifiedSavedPort =
                if (savedPort in 1..65535 && isWifiOk && runAttemptCount == 0 && AdbPortProber.isPortOpen(savedPort, 400)) {
                    savedPort
                } else {
                    -1
                }

            val port =
                when {
                    tcpPort > 0 && isWifiOk && AdbPortProber.isPortOpen(tcpPort, 400) -> tcpPort
                    verifiedSavedPort > 0 -> verifiedSavedPort
                    else ->
                        callbackFlow {
                            // Android 17 blocks the mDNS lookup until the user allows local network
                            // access. A worker can't show the prompt, so say so instead of timing out.
                            LocalNetworkConsent.requireOrThrow(applicationContext)
                            val adbMdns =
                                AdbMdns(applicationContext, AdbMdns.TLS_CONNECT) { p ->
                                    if (p > 0) trySend(p)
                                }

                            var awaitingAuth = false
                            var timeoutJob: Job? = null

                            var unlockReceiver: BroadcastReceiver? = null
                            // Samsung firmware aggressively resets adb_wifi_enabled to 0 on boot
                            // (observed on One UI 6/7/8). Track how many times we've re-enabled it
                            // so we don't loop forever — after MAX_SAMSUNG_RESETS we fall through to
                            // the normal handleAuth() path.
                            var samsungResetCount = 0
                            val maxSamsungResets =
                                if (
                                    Build.MANUFACTURER.equals("samsung", ignoreCase = true)
                                ) {
                                    4
                                } else {
                                    0
                                }

                            fun startDiscoveryWithTimeout() {
                                adbMdns.start()
                                timeoutJob?.cancel()
                                timeoutJob =
                                    launch {
                                        delay(15_000)
                                        val fallbackLoopbackPort =
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                AdbPortProber.findActiveLoopbackPort(applicationContext)
                                            }
                                        if (fallbackLoopbackPort in 1..65535) {
                                            timber.log.Timber
                                                .tag("AdbStartWorker")
                                                .i("mDNS timed out, falling back to active loopback port %d", fallbackLoopbackPort)
                                            trySend(fallbackLoopbackPort)
                                        } else {
                                            close(TimeoutException("Timed out during mDNS port discovery"))
                                        }
                                    }
                            }

                            fun handleAuth() {
                                // With no Wi-Fi there's nothing to authorize: Android turns the
                                // setting back off at once and never asks. Waiting for an answer
                                // then cancelled the discovery timeout and hung until WorkManager
                                // stopped the run. Keep discovery running so the timeout's loopback
                                // fallback still happens. Adapted from Shizuku-Next
                                // (rushiranpise/Shizuku-Next, Apache-2.0).
                                if (!ShizukuSettings.isForceStartWadbEnabled() &&
                                    !af.shizuku.manager.utils.NetworkStateHelper
                                        .isWifiConnected(applicationContext) &&
                                    !af.shizuku.manager.utils.NetworkStateHelper
                                        .isHotspotEnabled(applicationContext)
                                ) {
                                    timber.log.Timber
                                        .tag("AdbStartWorker")
                                        .i("Wireless debugging turned off with no Wi-Fi; not waiting for authorization")
                                    return
                                }
                                val km = applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                                if (km.isKeyguardLocked) {
                                    val notification = ShizukuReceiverStarter.buildForegroundNotification(applicationContext)
                                    // On Android 14+ (API 34), ForegroundInfo must declare a foreground
                                    // service type (one the manifest lists for SystemForegroundService) or
                                    // the OS throws InvalidForegroundServiceTypeException. specialUse, not
                                    // shortService: the OS stops a shortService after about 3 minutes, and
                                    // this run may wait for the unlock and then for the adbd dialog.
                                    val foregroundInfo =
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                            ForegroundInfo(
                                                ShizukuReceiverStarter.FOREGROUND_NOTIFICATION_ID,
                                                notification,
                                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                                            )
                                        } else {
                                            ForegroundInfo(ShizukuReceiverStarter.FOREGROUND_NOTIFICATION_ID, notification)
                                        }
                                    // Only once the foreground notification is really up does this
                                    // run's identical progress step aside; if promotion fails, the
                                    // progress stays the one visible sign of the start.
                                    launch {
                                        try {
                                            setForeground(foregroundInfo)
                                            setProgress(workDataOf(KEY_STEP to StartNotificationState.Step.FOREGROUND.name))
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            timber.log.Timber
                                                .tag("AdbStartWorker")
                                                .w(e, "doWork: foreground promotion failed")
                                        }
                                    }

                                    val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                                    unlockReceiver =
                                        object : BroadcastReceiver() {
                                            override fun onReceive(
                                                context: Context,
                                                intent: Intent,
                                            ) {
                                                if (intent.action == Intent.ACTION_USER_PRESENT) {
                                                    runCatching { context.unregisterReceiver(this) }
                                                    unlockReceiver = null
                                                    // If the user has configured network protection and the
                                                    // current network is untrusted (open, captive portal, or
                                                    // not in the SSID trust list), suppress wireless debugging
                                                    // re-activation on unlock to avoid repeated auth dialogs.
                                                    if (NetworkTrust.shouldBlockTcp(context)) {
                                                        close(SecurityException("Wireless debugging suppressed on unlock: network is not trusted"))
                                                    } else {
                                                        af.shizuku.manager.utils.SettingsHelper
                                                            .putGlobalSafely(applicationContext, "adb_wifi_enabled", 1)
                                                    }
                                                }
                                            }
                                        }
                                    ContextCompat.registerReceiver(
                                        applicationContext,
                                        unlockReceiver,
                                        filter,
                                        ContextCompat.RECEIVER_NOT_EXPORTED,
                                    )
                                } else {
                                    awaitingAuth = true
                                }
                                timeoutJob?.cancel()
                                adbMdns.stop()
                            }

                            val observer =
                                object : ContentObserver(null) {
                                    override fun onChange(selfChange: Boolean) {
                                        when (Settings.Global.getInt(cr, "adb_wifi_enabled", 0)) {
                                            0 ->
                                                if (awaitingAuth) {
                                                    close(SecurityException("Network is not authorized for wireless debugging"))
                                                } else if (samsungResetCount < maxSamsungResets) {
                                                    // Samsung firmware reset detected — re-enable wireless
                                                    // debugging with brief exponential backoff rather than
                                                    // falling through to handleAuth() (which stops discovery).
                                                    samsungResetCount++
                                                    launch {
                                                        delay(300L * samsungResetCount)
                                                        af.shizuku.manager.utils.SettingsHelper
                                                            .putGlobalSafely(applicationContext, "adb_wifi_enabled", 1)
                                                    }
                                                } else {
                                                    handleAuth()
                                                }
                                            1 -> startDiscoveryWithTimeout()
                                        }
                                    }
                                }

                            af.shizuku.manager.utils.SettingsHelper
                                .putGlobalSafely(applicationContext, "adb_wifi_enabled", 1)
                            cr.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false, observer)
                            startDiscoveryWithTimeout()

                            awaitClose {
                                adbMdns.stop()
                                timeoutJob?.cancel()
                                cr.unregisterContentObserver(observer)
                                // Already unregistered by onReceive is fine; a throw here would mask the result.
                                unlockReceiver?.let { runCatching { applicationContext.unregisterReceiver(it) } }
                            }
                        }.first()
                }

            timber.log.Timber
                .tag("AdbStartWorker")
                .i("doWork: resolved port %d, starting ADB client", port)
            AdbStarter.startAdb(applicationContext, port)
            Starter.waitForBinder()
            timber.log.Timber
                .tag("AdbStartWorker")
                .i("doWork: Shizuku service successfully started and binder ready on port %d", port)
            dismissNotifications(applicationContext)

            return Result.success()
        } catch (e: CancellationException) {
            // Whether WorkManager runs this request again (a stop by the system) or not (Cancel,
            // REPLACE) is its decision, and the notification follows it from WorkInfo.
            val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopReason else -1
            timber.log.Timber
                .tag("AdbStartWorker")
                .w("doWork: job cancelled (stopReason=%d)", reason)
            throw e
        } catch (e: AdbAuthPendingException) {
            // Another start holds the one authorisation dialog. It owns the state machine and the
            // unanswered marker; stand down without touching either (and without retrying, which
            // would just stand down again).
            timber.log.Timber
                .tag("AdbStartWorker")
                .i("doWork: stood down: %s", e.message)
            return Result.failure()
        } catch (e: LocalNetworkConsentNeededException) {
            // Waiting on the user, not failing: discovery never started, and a retry would stop at
            // the same place. The card's Allow raises the system prompt and then starts again.
            timber.log.Timber
                .tag("AdbStartWorker")
                .w("doWork: waiting for the user to allow local network access")
            LocalNetworkConsent.reportPending(applicationContext)
            if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) {
                ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPED)
            }
            return Result.failure()
        } catch (e: AdbAuthTimeoutException) {
            // Retrying (WorkManager backoff) would open a new connection and raise a new dialog.
            // Stop here; the notification's "Attempt now" or the next explicit start tries again.
            timber.log.Timber
                .tag("AdbStartWorker")
                .w(e, "doWork: authorisation dialog not answered, not retrying")
            af.shizuku.manager.doctor.StartFailureLog
                .record(af.shizuku.manager.doctor.StartFailureLog.Kind.AUTH_TIMEOUT)
            if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) {
                ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPED)
            }
            // The marker was recorded when the key was offered (AdbClient) and stays: a server
            // that happens to be running did not come from this offer, and its key is still
            // not authorised.
            return Result.failure()
        } catch (e: Exception) {
            val ignored =
                listOf(
                    EOFException::class,
                    SecurityException::class,
                    TimeoutException::class,
                    java.net.ConnectException::class,
                    java.net.SocketException::class,
                    java.net.SocketTimeoutException::class,
                )
            // mDNS timeouts, an untrusted network and dropped sockets are expected while Wi-Fi
            // changes; as errors they were the top crash-report source (SHIZUKUPLUS-9K/9T/9R).
            val transient = ignored.any { it.isInstance(e) }
            // Remembered for Service Doctor, which offers the matching repair.
            when {
                e is TimeoutException && e.message?.contains("mDNS") == true ->
                    af.shizuku.manager.doctor.StartFailureLog
                        .record(af.shizuku.manager.doctor.StartFailureLog.Kind.MDNS_TIMEOUT)
                af.shizuku.manager.doctor.StartFailureLog
                    .isAdbKeyFailure(e) ->
                    af.shizuku.manager.doctor.StartFailureLog
                        .record(af.shizuku.manager.doctor.StartFailureLog.Kind.ADB_KEY)
            }
            timber.log.Timber
                .tag("AdbStartWorker")
                .log(if (transient) android.util.Log.WARN else android.util.Log.ERROR, e, "doWork: failed on runAttempt %d: %s", runAttemptCount, e.message)
            // Only show error notification if it's not a common transient error,
            // or if we've already tried several times and it's still failing.
            if (ignored.none { it.isInstance(e) } || runAttemptCount >= 5) {
                if (e !is SecurityException && e !is TimeoutException) {
                    showErrorNotification(applicationContext, e)
                }
            }

            // Reset STARTING → STOPPED so update() can re-detect the real state.
            // Without this, update() perpetually preserves STARTING (binder never
            // arrived) and every subsequent button click shows "already starting".
            if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) {
                ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPED)
            }
            if (ShizukuStateMachine.update() == ShizukuStateMachine.State.RUNNING) {
                // A server is up despite the exception (e.g. the connection dropped after the
                // starter command ran). That does not show the key was accepted, so the
                // unanswered marker is left to AdbClient, which clears it on acceptance.
                return Result.success()
            } else {
                // After repeated mDNS timeouts, suggest TCP Mode — the device may be
                // blocking multicast (common on Vivo/FunTouchOS and some corporate Wi-Fi).
                if (e is TimeoutException && runAttemptCount >= 2) {
                    showMdnsBlockedSuggestion(applicationContext)
                }
                return Result.retry()
            }
        }
    }

    private fun Throwable.toUserMessage(context: Context): String =
        when {
            this is java.net.ConnectException || this is java.net.SocketTimeoutException ->
                context.getString(R.string.wadb_error_cannot_connect)
            this is java.util.concurrent.TimeoutException ->
                context.getString(R.string.wadb_error_discovery_timeout)
            this is javax.net.ssl.SSLException ->
                context.getString(R.string.wadb_error_ssl_mismatch)
            this is SecurityException ->
                context.getString(R.string.wadb_error_not_authorized)
            else -> context.getString(R.string.wadb_error_generic_short)
        }

    // After repeated discovery timeouts the device may be blocking multicast. The advice is TCP
    // Mode, so it is moot once that is on or a server is up anyway; a server reaching RUNNING
    // clears it (ShizukuIssues.clearStartProblems).
    private fun showMdnsBlockedSuggestion(context: Context) {
        if (ShizukuSettings.getTcpMode() || ShizukuStateMachine.isRunning()) return
        val enableTcp =
            PendingIntent.getBroadcast(
                context,
                20,
                Intent(context, af.shizuku.manager.receiver.TcpGuardReceiver::class.java)
                    .setAction(af.shizuku.manager.receiver.TcpGuardReceiver.ACTION_ENABLE_TCP_MODE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        ShizukuIssues.report(
            context,
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_PORT_DISCOVERY,
                ShizukuIssues.Severity.URGENT,
                context.getString(R.string.wadb_mdns_blocked_title),
                context.getString(R.string.wadb_mdns_blocked_text),
                listOf(ShizukuIssues.Action(context.getString(R.string.issue_turn_on_tcp_mode), enableTcp)),
            ),
        )
    }

    private fun showErrorNotification(
        context: Context,
        e: Exception,
    ) {
        val shortMsg = e.toUserMessage(context)
        val bugReport =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, BugReportDialogActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        ShizukuIssues.report(
            context,
            // Urgent: Shizuku+ isn't running and won't be until this is dealt with, which the
            // default "when it stops or needs you" level is for. As a PROBLEM it posted nothing.
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_START_FAILED,
                ShizukuIssues.Severity.URGENT,
                context.getString(R.string.issue_start_failed_title),
                e.message?.take(120)?.let { "$shortMsg\n\n$it" } ?: shortMsg,
                listOf(ShizukuIssues.retryAction(context), ShizukuIssues.openDoctorAction(context)),
                bugReport,
            ),
        )
    }

    companion object {
        /**
         * Asks for a background start. Returns at once: whether to enqueue is decided off the main
         * thread from WorkManager's state (nothing happens while a worker is already running), and
         * the notification then shows whatever WorkManager holds.
         */
        fun enqueue(
            context: Context,
            explicit: Boolean = false,
        ) {
            // An early out only: enqueueStart decides again, as one step with the enqueue.
            if (AdbAuthWait.isWaiting()) {
                timber.log.Timber
                    .tag("AdbStartWorker")
                    .i("enqueue skipped: waiting for the adbd authorisation dialog")
                return
            }
            // WorkManager uses credential-encrypted storage which is unavailable during direct boot.
            // Skip enqueueing until the user has unlocked their device.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val um = context.getSystemService(android.os.UserManager::class.java)
                if (um != null && !um.isUserUnlocked) return
            }

            val waitsForWifi = EnvironmentUtils.isWifiRequired() && !ShizukuSettings.isForceStartWadbEnabled()
            val cb = Constraints.Builder()
            if (waitsForWifi) {
                cb.setRequiredNetworkType(NetworkType.CONNECTED)
            }
            val request =
                OneTimeWorkRequestBuilder<AdbStartWorker>()
                    .setConstraints(cb.build())
                    .setInputData(workDataOf(KEY_EXPLICIT to explicit, KEY_REQUESTED_AT to AdbAuthWait.clockMs()))
                    .build()
            ShizukuReceiverStarter.enqueueStart(context, request, explicit)
        }

        /** Cancels the start work, queued or running, and dismisses its "not answered" notice. */
        fun cancel(
            context: Context,
            then: (() -> Unit)? = null,
        ) = ShizukuReceiverStarter.cancelStarts(context, then)

        /** Clears this worker's problems; also removes the notifications older versions posted. */
        @JvmStatic
        fun dismissNotifications(context: Context) {
            ShizukuIssues.clearStartProblems(context)
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                nm.cancel(NOTIFICATION_ID)
                nm.cancel(NOTIFICATION_ID_MDNS_BLOCKED)
            } catch (_: Exception) {
            }
        }

        const val UNIQUE_WORK_NAME = "adb_start_worker"

        /** How often one start may begin again because adbd restarted under it. */
        private const val MAX_ADBD_RESTARTS = 3
        private const val ADBD_RESTART_WAIT_MS = 500L

        // The progress key a running worker publishes its StartNotificationState.Step under.
        internal const val KEY_STEP = "step"

        // The request came from the user's own hand (or a path that deliberately allows a new dialog).
        private const val KEY_EXPLICIT = "explicit"
        private const val KEY_REQUESTED_AT = "requested_at"
        const val CHANNEL_ID = "AdbStartWorker"
        const val NOTIFICATION_ID = 1448
        const val NOTIFICATION_ID_MDNS_BLOCKED = 1449
    }
}
