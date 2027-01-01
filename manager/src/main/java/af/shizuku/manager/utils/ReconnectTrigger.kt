package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import timber.log.Timber

/**
 * Re-attempts the startup connection when Wi-Fi comes back and Shizuku isn't running.
 *
 * Covers the common "phone booted without Wi-Fi, joined it a minute later" case, where the
 * boot-time attempt ran too early for Wireless Debugging. Strictly opt-in via the user's existing
 * "start on boot" choice, never after a deliberate stop ([UserStopFlag]), and it never replaces
 * work already in flight (the start is enqueued with KEEP, see [ShizukuReceiverStarter.start]).
 */
object ReconnectTrigger {
    private const val TAG = "ReconnectTrigger"
    private const val DEBOUNCE_MS = 15_000L

    // The callback reports the current network as soon as it is registered, during cold start,
    // before a server that is already running has delivered its binder. Re-check once after this.
    private const val COLD_START_GRACE_MS = 5_000L

    @Volatile private var installedAt = 0L

    @Volatile private var graceRecheckPosted = false

    @Volatile private var lastAttemptAt = 0L

    /**
     * The Watchdog saw the server go down together with Wi-Fi and wants it back when Wi-Fi is.
     * In memory only: after a reboot, Start on boot alone decides.
     */
    @Volatile internal var restartWhenBack = false

    @Volatile private var lastRepairAt = 0L

    @Volatile private var registered = false

    /** The Wi-Fi/Ethernet network last seen, so onLost can tell whether it was the LAN that dropped. */
    @Volatile private var lanNetwork: Network? = null

    @Volatile private var lastObservedWifiAdbEnabled: Boolean? = null

    @androidx.annotation.VisibleForTesting
    internal var stateProviderForTesting: (() -> ShizukuStateMachine.State)? = null

    @Synchronized
    fun install(context: Context) {
        if (registered) return
        val app = context.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            lastObservedWifiAdbEnabled = isWifiAdbEnabled(app)
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(WIFI_KEY),
                false,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        onWifiAdbSettingChanged(app, isWifiAdbEnabled(app))
                    }
                },
            )
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        caps: NetworkCapabilities,
                    ) {
                        val lan =
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        if (lan) lanNetwork = network
                        if (lan && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)) maybeReconnect(app)
                    }

                    override fun onLost(network: Network) {
                        if (network != lanNetwork) return
                        lanNetwork = null
                        runCatching {
                            af.shizuku.manager.database.ActivityLogManager.log(
                                "Shizuku",
                                app.packageName,
                                "Connection: Wi-Fi lost" + if (ShizukuStateMachine.isRunning()) " while Shizuku was running" else "",
                            )
                        }
                    }
                },
            )
            registered = true
            installedAt = android.os.SystemClock.elapsedRealtime()
        }.onFailure { Timber.tag(TAG).w(it, "Could not register reconnect trigger") }
    }

    internal fun watchdogWantsRestart() =
        restartWhenBack && ShizukuSettings.getWatchdog() && ShizukuSettings.isWatchdogAutoRestartEnabled()

    private fun maybeReconnect(context: Context) {
        val sinceInstall = android.os.SystemClock.elapsedRealtime() - installedAt
        if (sinceInstall < COLD_START_GRACE_MS) {
            if (!graceRecheckPosted) {
                graceRecheckPosted = true
                android.os
                    .Handler(android.os.Looper.getMainLooper())
                    .postDelayed({ runCatching { maybeReconnect(context) } }, COLD_START_GRACE_MS - sinceInstall)
            }
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < DEBOUNCE_MS) return
        restoreWirelessDebuggingIfDropped(context)
        val um = context.getSystemService(UserManager::class.java)
        val eligible =
            runCatching {
                (ShizukuSettings.getStartOnBoot(context) || watchdogWantsRestart()) &&
                    !UserStopFlag.isSet() &&
                    !ShizukuStateMachine.isRunning() &&
                    !rikka.shizuku.Shizuku.pingBinder() &&
                    ShizukuStateMachine.get() != ShizukuStateMachine.State.STARTING &&
                    (um == null || um.isUserUnlocked) &&
                    (
                        ShizukuSettings.getLastLaunchMode() != ShizukuSettings.LaunchMethod.ADB ||
                            ShizukuSettings.getTcpMode() ||
                            af.shizuku.manager.utils.EnvironmentUtils
                                .getAdbTcpPort() > 0 ||
                            context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    )
            }.getOrDefault(false)
        if (!eligible) return
        lastAttemptAt = now
        Timber.tag(TAG).i("Wi-Fi available while Shizuku is not running - retrying start")
        runCatching {
            af.shizuku.manager.database.ActivityLogManager
                .log("Shizuku", context.packageName, "Connection: Wi-Fi available, retrying start")
        }
        runCatching { ShizukuReceiverStarter.start(context, forceStart = false) }
            .onFailure { Timber.tag(TAG).w(it, "Reconnect start failed") }
    }

    /**
     * Android resets adb_wifi_enabled to 0 when Wi-Fi drops. With a live server that is wanted over
     * wireless debugging, put it back so the next start does not need the user to re-enable it.
     * Skips every case where a 0 is deliberate: user stop, auto-disable, TCP mode, untrusted network.
     * Writes only when the value is not already 1, and the caller's debounce bounds the rate.
     */
    private fun restoreWirelessDebuggingIfDropped(context: Context) {
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val wanted =
            runCatching {
                ShizukuStateMachine.isRunning() &&
                    !UserStopFlag.isSet() &&
                    ShizukuSettings.getLastLaunchMode() == ShizukuSettings.LaunchMethod.ADB &&
                    !ShizukuSettings.getTcpMode() &&
                    !ShizukuSettings.getAutoDisableUsbDebugging()
            }.getOrDefault(false)
        if (!wanted) return
        val current =
            runCatching {
                android.provider.Settings.Global
                    .getInt(context.contentResolver, WIFI_KEY, 0)
            }.getOrDefault(0)
        if (current == 1) return
        // A refused write (Android 17 without Shizuku) must not be retried on every callback.
        val now = System.currentTimeMillis()
        if (now - lastRepairAt < DEBOUNCE_MS) return
        lastRepairAt = now
        // Off the callback thread: the Android 17 fallback runs `settings put` through the shell.
        Thread {
            runCatching {
                if (NetworkTrust.shouldBlockTcp(context)) return@runCatching
                if (SettingsHelper.putGlobalSafely(context, WIFI_KEY, 1)) {
                    Timber.tag(TAG).i("Restored adb_wifi_enabled after Wi-Fi reconnect")
                }
            }.onFailure { Timber.tag(TAG).w(it, "adb_wifi_enabled restore failed") }
        }.start()
    }

    private fun isWifiAdbEnabled(context: Context): Boolean =
        runCatching {
            Settings.Global.getInt(context.contentResolver, WIFI_KEY, 0) != 0
        }.getOrDefault(false)

    @androidx.annotation.VisibleForTesting
    internal fun resetWifiObserverForTesting(initialEnabled: Boolean? = null) {
        lastObservedWifiAdbEnabled = initialEnabled
        stateProviderForTesting = null
    }

    /**
     * When the user switches Wireless debugging off on Wi-Fi (1 -> 0), count it as a user stop so
     * Watchdog and AdbStartWorker don't turn it right back on (#353 in Shizuku-Next).
     * Wi-Fi disconnects and Shizuku+'s own writes are ignored.
     */
    internal fun onWifiAdbSettingChanged(
        context: Context,
        enabled: Boolean,
    ): Boolean {
        val wasEnabled = lastObservedWifiAdbEnabled
        lastObservedWifiAdbEnabled = enabled
        if (wasEnabled != true || enabled) return false
        if (!shouldTreatWifiAdbOffAsUserStop(context)) return false
        Timber.tag(TAG).i("Wireless debugging switched off while on Wi-Fi — marking user stop")
        UserStopFlag.mark()
        runCatching {
            af.shizuku.manager.database.ActivityLogManager.log(
                "Shizuku",
                context.packageName,
                "Connection: Wireless debugging switched off by user; pausing auto-restart",
            )
        }
        runCatching {
            af.shizuku.manager.worker.AdbStartWorker
                .cancel(context)
        }
        return true
    }

    internal fun shouldTreatWifiAdbOffAsUserStop(context: Context): Boolean {
        if (!ShizukuSettings.isStopOnWirelessAdbOffEnabled()) return false
        if (SettingsHelper.wasRecentInternalWifiOff()) return false
        if (ShizukuSettings.getLastLaunchMode() != ShizukuSettings.LaunchMethod.ADB) return false
        val currentState = stateProviderForTesting?.invoke() ?: ShizukuStateMachine.get()
        if (currentState == ShizukuStateMachine.State.STARTING) return false
        if (UserStopFlag.isSet()) return false
        return NetworkStateHelper.isWifiConnected(context) || NetworkStateHelper.isHotspotEnabled(context)
    }

    private const val WIFI_KEY = "adb_wifi_enabled"
}
