package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import android.content.Context
import android.os.Build
import android.os.SystemProperties
import android.provider.Settings
import rikka.shizuku.Shizuku

private val appContext: Context
    get() =
        try {
            ShizukuApplication.appContext
        } catch (e: UninitializedPropertyAccessException) {
            // Fallback for very early access if possible, or just rethrow with better message
            throw IllegalStateException("EnvironmentUtils.appContext accessed before ShizukuApplication.appContext was initialized", e)
        }

object EnvironmentUtils {
    @JvmStatic
    fun isDropIn(context: Context? = null): Boolean {
        val target =
            context ?: try {
                appContext
            } catch (_: Exception) {
                null
            }
        return target?.packageName == "moe.shizuku.privileged.api"
    }

    @JvmStatic
    fun isWatch(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isWatch(appContext)

    @JvmStatic
    fun isTelevision(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isTelevision(appContext)

    fun isTlsSupported(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isTlsSupported(appContext)

    @JvmStatic
    fun isUsbConnected(context: Context? = null): Boolean =
        try {
            val ctx = context ?: appContext
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = ctx.registerReceiver(null, filter)
            val plugged = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, -1) ?: -1
            plugged == android.os.BatteryManager.BATTERY_PLUGGED_USB
        } catch (_: Exception) {
            val state = SystemProperties.get("sys.usb.state", "")
            state.contains("adb")
        }

    // Loopback connects answer in a few ms; the margin is for a busy device (boot, low memory) or a loaded CI
    // machine. A probe that is too tight reads "adbd not listening" and holds the start behind a Wi-Fi
    // constraint the device may never meet (the other probes in AdbPortProber use 150-600 ms).
    private const val LOOPBACK_PROBE_MS = 150

    fun isWifiRequired(allowNetworkProbe: Boolean = true): Boolean {
        if (ShizukuSettings.getTcpMode()) return false
        if (getLiveAdbTcpPort() > 0) return false
        if (!allowNetworkProbe) return true
        // adbd answering on loopback (5555, or the port the last start used) needs no Wi-Fi. The
        // start work's enqueue asks from a receiver's main thread, where a socket of its own
        // throws NetworkOnMainThreadException in a release build: probe on a thread of its own
        // there (AdbPortProber.firstListening), bounded, rather than assume Wi-Fi is needed and
        // hold the start behind a network constraint adbd's open port makes moot.
        val ports = listOf(5555, ShizukuSettings.getLastPort())
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return af.shizuku.manager.adb.AdbPortProber
                .firstListening(ports, LOOPBACK_PROBE_MS) <= 0
        }
        return ports.none {
            it in 1..65535 &&
                af.shizuku.manager.adb.AdbPortProber
                    .isPortOpen(it, LOOPBACK_PROBE_MS)
        }
    }

    // Warm up the root check eagerly when the class is loaded.
    // checkSuExists() just performs basic file stats and does not spawn an su process,
    // so it is safe and fast enough to run synchronously if needed.
    @Volatile
    private var isRootedCached: Boolean? = null

    @Volatile
    private var rootCheckedAtMs = 0L

    @Volatile
    private var rootRefreshRunning = false

    /** True while the running server is uid 0, which is how a temporary root shows up. */
    @Volatile
    private var serverIsRoot = false

    // Temporary root (exploit-based, common on recent Samsung builds) can appear or vanish while
    // the app is open, and often leaves no `su` binary at all. So the su result is re-checked
    // now and then instead of cached forever, and the running server's uid counts too.
    private const val ROOT_RECHECK_MS = 30_000L

    init {
        // Still prewarm in background to avoid any potential main thread hit during class load
        startRootCheck()
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                Thread({
                    serverIsRoot = runCatching { Shizuku.getUid() == 0 }.getOrDefault(false)
                    refreshRootNow()
                }, "root-uid-check").apply { isDaemon = true }.start()
            }
            Shizuku.addBinderDeadListener {
                serverIsRoot = false
                refreshRootNow()
            }
        }
    }

    /** Kick off an early root-availability check. Safe to call multiple times. */
    fun prewarmAsync() {
        if (isRootedCached == null) startRootCheck()
    }

    private fun refreshRootNow() {
        startRootCheck()
    }

    private fun startRootCheck() {
        if (rootRefreshRunning) return
        rootRefreshRunning = true
        val t =
            Thread({
                try {
                    isRootedCached =
                        try {
                            checkSuExists()
                        } catch (_: Exception) {
                            false
                        }
                    rootCheckedAtMs = android.os.SystemClock.elapsedRealtime()
                } finally {
                    rootRefreshRunning = false
                }
            }, "root-check")
        t.isDaemon = true
        t.start()
    }

    /**
     * Whether a usable `su` binary exists (root that survives a reboot). The cached result is
     * refreshed in the background once it is older than 30 s; it is computed synchronously only
     * the first time.
     */
    fun isRooted(): Boolean {
        var result = isRootedCached
        if (result == null) {
            result =
                try {
                    checkSuExists()
                } catch (_: Exception) {
                    false
                }
            isRootedCached = result
            rootCheckedAtMs = android.os.SystemClock.elapsedRealtime()
        } else if (android.os.SystemClock.elapsedRealtime() - rootCheckedAtMs > ROOT_RECHECK_MS) {
            startRootCheck()
        }
        return result
    }

    /**
     * Whether root is reachable right now, whether it is permanent (an `su` binary) or temporary
     * (the running server is uid 0). Use this to decide if a root-only feature can work; use
     * [isRooted] when the answer must also hold after a reboot.
     */
    fun isRootAvailableNow(): Boolean = serverIsRoot || isRooted()

    /**
     * Locates a usable `su` binary path across custom user settings, standard PATH, and modern
     * KernelSU / APatch / Magisk directories. Used as a direct ProcessBuilder fallback when
     * libsu's default `Shell.getShell()` cannot find `su` in the standard environment PATH.
     */
    @JvmStatic
    fun findSuBinary(): String? = findSuBinaries().firstOrNull()

    /**
     * Every `su` worth trying, best first: the user's custom path, then root managers' own
     * locations, then PATH. PATH can't go first: it lists /product/bin before /system/bin, and
     * some OEM builds (Moto, #669) ship a /product/bin/su that apps can't run, which hid
     * Magisk's su completely. Ones we can execute come before ones that merely exist.
     */
    fun findSuBinaries(): List<String> {
        val custom =
            runCatching {
                ShizukuSettings
                    .getPreferences()
                    .getString("custom_su_path", null)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && java.io.File(it).exists() }
                    ?.let { java.io.File(it).absolutePath }
            }.getOrNull()
        return (listOfNotNull(custom) + findStandardSuBinaries()).distinct()
    }

    private fun findStandardSuBinaries(): List<String> {
        val dirs = mutableListOf<String>()
        dirs.addAll(
            listOf(
                "/data/adb/ksu/bin",
                "/data/adb/ap/bin",
                "/data/adb/magisk",
                "/debug_ramdisk",
                "/sbin",
                "/system/bin",
                "/system/xbin",
            ),
        )
        System.getenv("PATH")?.split(":")?.let { dirs.addAll(it) }
        dirs.addAll(
            listOf(
                "/data/local/xbin",
                "/data/local/bin",
                "/system/sd/xbin",
                "/system/bin/failsafe",
                "/data/local",
            ),
        )
        val found =
            dirs
                .filter { it.isNotBlank() }
                .map { java.io.File(it, "su") }
                .filter { runCatching { it.exists() }.getOrDefault(false) }
                .map { it.absolutePath }
                .distinct()
        val (runnable, rest) = found.partition { runCatching { java.io.File(it).canExecute() }.getOrDefault(false) }
        return runnable + rest
    }

    private fun checkSuExists(): Boolean = findSuBinary() != null

    /**
     * Runs [command] through the `su` binary at [suPath] directly, bypassing libsu. The output is
     * drained so a chatty starter can't fill the pipe and stall, and the wait is bounded so an
     * unanswered root prompt can't hang the caller. Returns true only on exit code 0.
     */
    @JvmStatic
    fun runWithSuBinary(
        suPath: String,
        command: String,
        timeoutSeconds: Long = 15,
    ): Boolean {
        var proc: Process? = null
        var finished = false
        return try {
            proc = ProcessBuilder(suPath, "-c", command).redirectErrorStream(true).start()
            val p = proc
            Thread {
                runCatching {
                    p.inputStream.use { input ->
                        val buf = ByteArray(4096)
                        while (input.read(buf) >= 0) Unit
                    }
                }
            }.apply { isDaemon = true }.start()
            // Process.waitFor(timeout) and isAlive() are API 26+; poll exitValue() instead (minSdk 24).
            val deadline = android.os.SystemClock.uptimeMillis() + timeoutSeconds * 1000
            var exit: Int? = null
            while (exit == null && android.os.SystemClock.uptimeMillis() < deadline) {
                exit =
                    try {
                        p.exitValue()
                    } catch (_: IllegalThreadStateException) {
                        Thread.sleep(100)
                        null
                    }
            }
            finished = exit != null
            exit == 0
        } catch (e: Exception) {
            timber.log.Timber.w(e, "Direct su ($suPath) failed")
            false
        } finally {
            if (!finished) runCatching { proc?.destroy() }
        }
    }

    @JvmStatic
    fun isSamsung(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isSamsung()

    @JvmStatic
    fun getOneUiVersion(): Int =
        af.shizuku.common.util.EnvironmentUtils
            .getOneUiVersion()

    @JvmStatic
    fun isOneUi8(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isOneUi8()

    @JvmStatic
    fun isOppo(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isOppo()

    @JvmStatic
    fun isOnePlus(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isOnePlus()

    @JvmStatic
    fun getColorOsVersion(): String = SystemProperties.get("ro.build.version.opporom", "unknown")

    @JvmStatic
    fun isXiaomi(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isXiaomi()

    @JvmStatic
    fun getHyperOsVersion(): String = SystemProperties.get("ro.miui.ui.version.name", "unknown")

    @JvmStatic
    fun isTCL(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isTCL()

    @JvmStatic
    fun isDeX(context: Context): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isDeX(context)

    @JvmStatic
    fun isSecondaryUser(): Boolean =
        af.shizuku.common.util.EnvironmentUtils
            .isSecondaryUser()

    /**
     * Android 17 (API 37) redacts Settings.Global.ADB_ENABLED to 0 for third-party apps,
     * so a 0 reading no longer means USB debugging is actually disabled.
     */
    fun isAdbEnabled(): Boolean {
        if (Settings.Global.getInt(appContext.contentResolver, Settings.Global.ADB_ENABLED, 0) > 0) return true
        return Build.VERSION.SDK_INT >= 37
    }

    /**
     * The port adbd is listening on right now. Unlike [getAdbTcpPort] this ignores
     * persist.adb.tcp.port, which survives a reboot while adbd does not re-open it, so a stale
     * value would make [isWifiRequired] report that Wi-Fi is not needed.
     */
    fun getLiveAdbTcpPort(): Int {
        var port = SystemProperties.getInt("service.adb.tcp.port", -1)
        if (port == -1 && isTelevision() && !isTlsSupported()) port = ShizukuSettings.getTcpPort()
        return port
    }

    fun getAdbTcpPort(): Int {
        var port =
            af.shizuku.common.util.EnvironmentUtils
                .getAdbTcpPort()
        if (port == -1 && isTelevision() && !isTlsSupported()) port = ShizukuSettings.getTcpPort()
        return port
    }

    /**
     * Resolves a SAF directory URI to a physical file path for a given filename.
     */
    @JvmStatic
    fun resolveExportedPath(filename: String): String? {
        val uriStr = ShizukuSettings.getExportDirUri() ?: return null
        return try {
            val uri = android.net.Uri.parse(uriStr)
            var docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            if (docId.startsWith("raw:")) {
                docId = docId.removePrefix("raw:")
            }

            // Check for common volume patterns
            val basePath =
                when {
                    docId.startsWith("primary:") -> {
                        val relative = docId.removePrefix("primary:")
                        if (relative.isEmpty()) {
                            "/storage/emulated/0"
                        } else {
                            "/storage/emulated/0/$relative"
                        }
                    }
                    docId.contains(":") -> {
                        val parts = docId.split(":")
                        val volumeId = parts[0]
                        val relative = parts[1]
                        "/storage/$volumeId/$relative"
                    }
                    docId.startsWith("Download") || docId.startsWith("Documents") || docId.startsWith("Movies") -> {
                        "/storage/emulated/0/$docId"
                    }
                    else -> {
                        if (!docId.startsWith("/")) {
                            "/storage/emulated/0/$docId"
                        } else {
                            docId
                        }
                    }
                }

            val path = basePath.replace("//", "/") + "/" + filename
            path.replace("//", "/")
        } catch (_: Exception) {
            null
        }
    }
}
