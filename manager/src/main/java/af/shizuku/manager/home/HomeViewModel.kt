package af.shizuku.manager.home

import af.shizuku.manager.BuildConfig
import af.shizuku.manager.Manifest
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbMdns
import af.shizuku.manager.model.ServiceStatus
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.Logger.LOGGER
import af.shizuku.manager.utils.ShizukuSystemApis
import af.shizuku.manager.utils.StockShizukuCompat
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Parcel
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import com.airbnb.mvrx.Fail
import com.airbnb.mvrx.Loading
import com.airbnb.mvrx.MavericksViewModel
import com.airbnb.mvrx.MavericksViewModelFactory
import com.airbnb.mvrx.Success
import com.airbnb.mvrx.ViewModelContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import rikka.shizuku.server.ServerConstants

@Keep
class HomeViewModel(
    initialState: HomeState,
) : MavericksViewModel<HomeState>(initialState) {
    // Fetched lazily from application context; avoids a second constructor param that
    // triggers a bytecode register-count VerifyError in release (R8) builds.
    private val appContext: Context = ShizukuApplication.appContext

    private var adbMdns: AdbMdns? = null

    init {
        reload()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && EnvironmentUtils.isTlsSupported()) {
            startAdbPortDiscovery()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun startAdbPortDiscovery() {
        val observer =
            Observer<Int> { port ->
                setState { copy(discoveredAdbPort = port) }
            }
        adbMdns = AdbMdns(appContext, AdbMdns.TLS_CONNECT, observer).also { it.start() }

        // Probe loopback ports (5555, lastPort) in the background so 5G/cellular sessions
        // without Wi-Fi are immediately marked ready without waiting for mDNS discovery.
        viewModelScope.launch(Dispatchers.IO) {
            val loopbackPort =
                af.shizuku.manager.adb.AdbPortProber
                    .findActiveLoopbackPort(appContext)
            if (loopbackPort in 1..65535) {
                setState { copy(discoveredAdbPort = loopbackPort) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        adbMdns?.stop()
    }

    fun reload() {
        setState { copy(serviceStatus = Loading()) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val status = loadStatus()
                val companionInstalled = StockShizukuCompat.isStockShizukuInstalled(appContext)
                val compatHubInstalled = StockShizukuCompat.isCompatAppInstalled(appContext)
                val isOriginalRunning = StockShizukuCompat.isOriginalRunning()
                setState {
                    copy(
                        serviceStatus = Success(status),
                        companionInstalled = companionInstalled,
                        compatHubInstalled = compatHubInstalled,
                        isOriginalShizukuRunning = isOriginalRunning,
                    )
                }
            } catch (e: Exception) {
                LOGGER.w(e, "Failed to load Shizuku status")
                setState { copy(serviceStatus = Fail(e)) }
            }
        }
    }

    private fun loadStatus(): ServiceStatus {
        if (!Shizuku.pingBinder()) {
            LOGGER.d("Shizuku binder not available")
            return ServiceStatus()
        }

        val uid = Shizuku.getUid()
        val apiVersion = Shizuku.getVersion()
        // getServerPatchVersion() only reads the bindApplication cache; unlike getVersion()/getUid()
        // it has no direct-binder fallback. The manager's own client doesn't reliably receive that
        // oneway callback, so fall back to a direct binder call to read the running server's patch.
        // Keep unknown as -1 (patch 0 is a legitimate value); the display layer decides how to
        // render "unknown".
        val cachedPatch = Shizuku.getServerPatchVersion()
        val patchVersion = if (cachedPatch >= 0) cachedPatch else queryServerPatchVersion()
        val seContext =
            if (apiVersion >= 6) {
                try {
                    Shizuku.getSELinuxContext()
                } catch (tr: Throwable) {
                    LOGGER.w(tr, "getSELinuxContext")
                    null
                }
            } else {
                null
            }

        // checkRemotePermission enforceCallingPermission-gates on the caller being an attached
        // client; right after start the manager may not be attached yet, and an unguarded throw
        // here aborts the whole status load (reload() -> Fail -> shown as "not running") even though
        // pingBinder already confirmed the service is up. Treat a failure as "not granted".
        val permissionTest =
            try {
                Shizuku.checkRemotePermission("android.permission.GRANT_RUNTIME_PERMISSIONS") == PackageManager.PERMISSION_GRANTED
            } catch (e: Throwable) {
                LOGGER.w(e, "checkRemotePermission")
                false
            }

        try {
            ShizukuSystemApis.checkPermission(Manifest.permission.API_V23, BuildConfig.APPLICATION_ID, 0)
        } catch (e: Exception) {
            LOGGER.w(e, "Permission check failed")
        }

        // pingBinder() above already succeeded, so the service is reachable and running regardless
        // of whether the attach-gated getUid()/getVersion() calls returned valid values.
        val startMethod = detectStartMethod(uid)
        return ServiceStatus(uid, apiVersion, patchVersion, seContext, permissionTest, running = true, startMethod = startMethod)
    }

    private fun detectStartMethod(uid: Int): String {
        if (uid == 0) return "Root"
        if (uid != 2000) return "ADB"

        fun readProp(name: String): String {
            val direct = runCatching { android.os.SystemProperties.get(name, "") }.getOrDefault("")
            if (direct.isNotEmpty() && direct != "0" && direct != "-1") return direct
            val shizuku = runCatching { rikka.shizuku.ShizukuSystemProperties.get(name, "") }.getOrDefault("")
            return if (shizuku != "0" && shizuku != "-1") shizuku else ""
        }

        val tlsPort = readProp("service.adb.tls.port")
        val tcpPort =
            readProp("service.adb.tcp.port")
                .ifEmpty { readProp("persist.adb.tcp.port") }
                .ifEmpty {
                    val envPort =
                        af.shizuku.manager.utils.EnvironmentUtils
                            .getAdbTcpPort()
                    if (envPort > 0) envPort.toString() else ""
                }
        val usbState = readProp("sys.usb.state")
        val recordedTransport = ShizukuSettings.getLastStartTransport()
        val recordedPort = ShizukuSettings.getLastStartPort()

        // Prefer the transport recorded when Shizuku+ started the server, because Wireless ADB
        // and USB connections often turn off or unplug immediately after startup.
        return when (recordedTransport) {
            "wireless_adb" -> {
                val port = tlsPort.ifEmpty { if (recordedPort > 0) recordedPort.toString() else "" }
                if (port.isNotEmpty()) "Wireless ADB ($port)" else "Wireless ADB"
            }
            "adb_tcp" -> {
                val port = tcpPort.ifEmpty { if (recordedPort > 0) recordedPort.toString() else "" }
                if (port.isNotEmpty()) "ADB over TCP ($port)" else "ADB over TCP"
            }
            "adb_usb" -> "ADB (USB)"
            "device_owner" -> "Device Owner"
            else ->
                when {
                    tlsPort.isNotEmpty() -> "Wireless ADB ($tlsPort)"
                    tcpPort.isNotEmpty() -> "ADB over TCP ($tcpPort)"
                    usbState.contains("adb") -> "ADB (USB)"
                    else -> "ADB"
                }
        }
    }

    /**
     * Direct binder call for the running server's patch version, mirroring how Shizuku.getVersion()
     * falls back to requireService().getVersion(). Returns -1 if unavailable (e.g. a stock Shizuku
     * server that does not implement this transaction).
     */
    private fun queryServerPatchVersion(): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("moe.shizuku.server.IShizukuService")
            val binder = Shizuku.getBinder() ?: return -1
            // transact() returns false when the server doesn't implement this code (e.g. a stock
            // Shizuku server). Treat that as "unknown" rather than calling readException(), which
            // would throw and log noise for an expected outcome.
            if (!binder.transact(ServerConstants.BINDER_TRANSACTION_getServerPatchVersion, data, reply, 0)) {
                return -1
            }
            reply.readException()
            reply.readInt()
        } catch (e: Throwable) {
            LOGGER.w(e, "queryServerPatchVersion failed")
            -1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun checkBatteryOptimization() {
        if (EnvironmentUtils.isTelevision()) return
        if (!ShizukuSettings.getStartOnBoot(appContext) && !ShizukuSettings.getWatchdog()) return
        // Judge by what the system actually does to the app, not only the Android doze flag: on
        // Samsung the "Never sleeping apps" list does not flip isIgnoringBatteryOptimizations, so
        // a fixed device kept getting the prompt on every launch.
        val protected =
            af.shizuku.manager.utils.DeviceOptimizer
                .backgroundState(appContext) ==
                af.shizuku.manager.utils.DeviceOptimizer.BackgroundState.PROTECTED
        val show =
            !protected &&
                !af.shizuku.manager.utils.DeviceOptimizer
                    .isNagSnoozed()
        setState { copy(shouldShowBatteryOptimizationSnackbar = show) }
    }

    fun setEditMode(active: Boolean) {
        setState { copy(isEditMode = active) }
    }

    fun updateGrantedAppCount(count: Int) {
        ShizukuSettings.setLastGrantedAppCount(count)
        setState { copy(grantedAppCount = count) }
    }

    @Keep
    companion object : com.airbnb.mvrx.MavericksViewModelFactory<HomeViewModel, HomeState> {
        override fun create(
            viewModelContext: com.airbnb.mvrx.ViewModelContext,
            state: HomeState,
        ): HomeViewModel {
            val cached = ShizukuSettings.getLastGrantedAppCount()
            val initial =
                if (state.grantedAppCount == null && cached >= 0) {
                    state.copy(grantedAppCount = cached)
                } else {
                    state
                }
            return HomeViewModel(initial)
        }
    }
}
