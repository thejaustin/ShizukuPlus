package af.shizuku.manager.service

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.NetworkTrust
import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * Local ADB-bypass proxy that accepts connections on 127.0.0.1:15555.
 *
 * This provides a simple line-based command protocol (NOT the ADB wire protocol)
 * for on-device apps to send privileged shell commands via Shizuku.
 * Each line sent is treated as a shell command; output lines are sent back.
 * Connection ends when client closes the socket or sends "exit".
 *
 * For real ADB tool compatibility without WiFi, use [enableAdbTcp] which
 * configures adbd to listen on TCP/IP via Shizuku's privileged shell.
 */
class AdbProxyService : Service() {
    companion object {
        private const val TAG = "AdbProxyService"
        const val PROXY_PORT = 15555

        private fun execShellCommand(cmd: Array<String>): Boolean {
            // Entire body in try-catch: pingBinder() can throw IllegalStateException on some
            // vendor binder states (race between connected check and actual call).
            return try {
                if (Shizuku.pingBinder()) {
                    // newProcess() is a Java platform type: returns null on some chipsets (MT6833)
                    // when the binder is alive but process spawn fails. Treat null as failure.
                    val p =
                        Shizuku.newProcess(cmd, null, null)
                            ?: return false
                    try {
                        p.waitFor() == 0
                    } finally {
                        // waitFor() can throw if the binder dies mid-command; destroy in finally
                        // so the process handle doesn't leak on that path.
                        try {
                            p.destroy()
                        } catch (_: Exception) {
                        }
                    }
                } else if (com.topjohnwu.superuser.Shell
                        .getShell()
                        .isRoot
                ) {
                    com.topjohnwu.superuser.Shell
                        .cmd(*cmd)
                        .exec()
                        .isSuccess
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            }
        }

        /** Configures adbd TCP mode via Shizuku or Root. */
        fun enableAdbTcp(port: Int = 5555): Boolean {
            if (NetworkTrust.shouldBlockTcp(ShizukuApplication.appContext)) return false
            if (!Shizuku.pingBinder() &&
                !com.topjohnwu.superuser.Shell
                    .getShell()
                    .isRoot
            ) {
                Timber.tag(TAG).w("Shizuku service is not running and no root - cannot enable adbd TCP mode")
                return false
            }
            // Both debugging switches off: restarting adbd would bring it back against the user's
            // choice. Android 17 redacts ADB_ENABLED to 0, so the check only runs below it.
            if (android.os.Build.VERSION.SDK_INT < 37) {
                val bothOff =
                    runCatching {
                        val cr = af.shizuku.manager.ShizukuApplication.appContext.contentResolver
                        android.provider.Settings.Global
                            .getInt(cr, android.provider.Settings.Global.ADB_ENABLED, 0) == 0 &&
                            android.provider.Settings.Global
                                .getInt(cr, "adb_wifi_enabled", 0) == 0
                    }.getOrDefault(false)
                if (bothOff) {
                    Timber.tag(TAG).i("USB and wireless debugging are off - not restarting adbd for TCP mode")
                    return false
                }
            }
            return try {
                val currentPort = EnvironmentUtils.getAdbTcpPort()
                if (currentPort == port ||
                    af.shizuku.manager.adb.AdbPortProber
                        .isPortOpen(port, 300)
                ) {
                    // Port is already active; ensure persistent property is set so it survives reboot
                    execShellCommand(arrayOf("setprop", "persist.adb.tcp.port", port.toString()))
                    return true
                }

                // Step 1: Set the TCP port property
                execShellCommand(arrayOf("setprop", "service.adb.tcp.port", port.toString()))

                // Also set the persistent property so TCP mode survives reboots
                execShellCommand(arrayOf("setprop", "persist.adb.tcp.port", port.toString()))

                // Step 2: Restart adbd — try multiple approaches for vendor compatibility
                // Primary: ctl.restart is the most compatible init signal (works on AOSP, Samsung, Xiaomi)
                var restarted = execShellCommand(arrayOf("setprop", "ctl.restart", "adbd"))

                if (!restarted || EnvironmentUtils.isSamsung()) {
                    // Samsung specific: sometimes ctl.restart is ignored, toggling the property forces a restart
                    execShellCommand(arrayOf("setprop", "adb.network.port", port.toString()))

                    // Fallback A: explicit stop/start (AOSP init services)
                    val stopped = execShellCommand(arrayOf("stop", "adbd"))
                    val fallbackRestarted =
                        if (stopped) {
                            execShellCommand(arrayOf("start", "adbd"))
                        } else {
                            // Fallback B: pkill lets init auto-restart the daemon
                            execShellCommand(arrayOf("pkill", "adbd"))
                        }
                    restarted = restarted || fallbackRestarted
                }

                // Invalidate the pin only once adbd has actually been asked to restart. A failed
                // restart leaves the existing pin in place.
                if (restarted) {
                    af.shizuku.manager.adb.AdbServerPin
                        .store()
                        .clear()
                }

                Timber.tag(TAG).i("adbd TCP mode enabled on port $port")
                restarted
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to enable adbd TCP mode")
                false
            }
        }

        /** Disables adbd TCP mode, reverting to USB only. */
        fun disableAdbTcp(): Boolean {
            if (!Shizuku.pingBinder() &&
                !com.topjohnwu.superuser.Shell
                    .getShell()
                    .isRoot
            ) {
                Timber.tag(TAG).w("Shizuku service is not running and no root - cannot disable adbd TCP mode")
                return false
            }
            return try {
                // Set port to -1 (disabled) and restart adbd
                execShellCommand(arrayOf("setprop", "service.adb.tcp.port", "-1"))

                // Clear the persistent property too
                execShellCommand(arrayOf("setprop", "persist.adb.tcp.port", ""))

                // Use same multi-fallback restart
                var restarted = execShellCommand(arrayOf("setprop", "ctl.restart", "adbd"))
                if (!restarted) {
                    val stopped = execShellCommand(arrayOf("stop", "adbd"))
                    restarted = if (stopped) execShellCommand(arrayOf("start", "adbd")) else false
                }

                // Invalidate the pin only once adbd has actually been asked to restart.
                if (restarted) {
                    af.shizuku.manager.adb.AdbServerPin
                        .store()
                        .clear()
                }

                Timber.tag(TAG).i("adbd TCP mode disabled")
                restarted
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to disable adbd TCP mode")
                false
            }
        }

        /**
         * Re-applies TCP mode / On-Device ADB TCP without requiring a manual re-toggle.
         *
         * Safe to call any time the binder *might* be up (Shizuku or root) — [enableAdbTcp]
         * and [execShellCommand] already no-op/fail quietly otherwise. Callers: the
         * ShizukuStateMachine RUNNING collector (ShizukuApplication) for the normal case, and
         * BootCompleteReceiver directly on BOOT_COMPLETED so a root-started adbd (no Shizuku
         * binder, so no RUNNING transition to key off) doesn't have to wait for one.
         */
        fun reapplyPersistedTcpSettings(context: android.content.Context) {
            try {
                NetworkTrust.permittedAdbTcpPort(context)?.let { enableAdbTcp(it) }
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "TCP mode auto-apply failed")
            }

            try {
                if (ShizukuSettings.isAdbProxyEnabled()) {
                    context.startService(Intent(context, AdbProxyService::class.java))
                }
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "ADB Proxy Service start failed")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private val clients: MutableSet<Socket> =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet()
    private var serverJob: Job? = null
    private var isProxyRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (ShizukuSettings.isAdbProxyEnabled() && !isProxyRunning) {
            startAdbProxy()
        } else if (!ShizukuSettings.isAdbProxyEnabled() && isProxyRunning) {
            stopAdbProxy()
            stopSelf()
        }
        return START_STICKY
    }

    private fun startAdbProxy() {
        Timber.tag(TAG).i("Starting Local Command Proxy on 127.0.0.1:$PROXY_PORT")
        isProxyRunning = true
        serverJob =
            serviceScope.launch {
                var socket: ServerSocket? = null
                runCatching {
                    // Bind only to loopback — never exposed to network
                    val bound = ServerSocket(PROXY_PORT, 8, InetAddress.getByName("127.0.0.1"))
                    socket = bound
                    bound.soTimeout = 0 // Block indefinitely waiting for connections
                    serverSocket = bound
                    Timber.tag(TAG).i("Proxy listening on 127.0.0.1:$PROXY_PORT")
                    while (isActive) {
                        try {
                            val client = bound.accept()
                            launch { handleClient(client) }
                        } catch (e: SocketException) {
                            if (isActive) Timber.tag(TAG).e(e, "Server socket error")
                            break
                        }
                    }
                }.onFailure { e ->
                    Timber.tag(TAG).e(e, "Proxy failed to start")
                    isProxyRunning = false
                }
                // Stop can land before serverSocket is published; this job always owns the close.
                runCatching { socket?.close() }
            }
    }

    private suspend fun handleClient(socket: Socket) {
        clients.add(socket)
        socket.use {
            socket.soTimeout = 0
            try {
                val handler =
                    af.shizuku.manager.adb
                        .FakeAdbClientHandler(this@AdbProxyService, socket)
                handler.loop()
            } catch (_: SocketException) {
                // Client disconnected — normal
            } catch (e: java.io.IOException) {
                // A peer that isn't an adb client, or one that hung up mid-message.
                Timber.tag(TAG).w("Client dropped: %s", e.message)
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Client error")
            } finally {
                clients.remove(socket)
            }
        }
    }

    private fun stopAdbProxy() {
        Timber.tag(TAG).i("Stopping Local Command Proxy")
        isProxyRunning = false
        serverJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        // handler.loop() blocks on the socket and ignores cancellation; closing unblocks it.
        clients.toList().forEach { runCatching { it.close() } }
        clients.clear()
    }

    override fun onDestroy() {
        stopAdbProxy()
        serviceScope.cancel()
        super.onDestroy()
    }
}
