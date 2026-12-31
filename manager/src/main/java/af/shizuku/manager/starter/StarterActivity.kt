package af.shizuku.manager.starter

import af.shizuku.core.ui.AppBarActivity
import af.shizuku.manager.AppConstants.EXTRA
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.AdbAuthWait
import af.shizuku.manager.adb.AdbKeyException
import af.shizuku.manager.adb.AdbStarter
import af.shizuku.manager.databinding.StarterActivityBinding
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.ManagerActivityLog
import af.shizuku.manager.utils.ShizukuStateMachine
import android.app.Application
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.activity.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import rikka.lifecycle.Resource
import rikka.lifecycle.Status
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLProtocolException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private class NotRootedException : Exception()

class StarterActivity : AppBarActivity() {
    private val viewModel: ViewModel by viewModels()
    private lateinit var binding: StarterActivityBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setHomeAsUpIndicator(R.drawable.ic_close_24)

        binding = StarterActivityBinding.inflate(layoutInflater, rootView, true)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars =
                insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type
                        .systemBars() or
                        androidx.core.view.WindowInsetsCompat.Type
                            .displayCutout(),
                )
            view.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        val isRoot = intent.getBooleanExtra(EXTRA_IS_ROOT, false)
        // ADB start connects to the wireless-debugging service over the local network / loopback,
        // which Android 16+ gates behind local-network access - request it before connecting (#317).
        // Only where Android enforces local-network access (Android 17 and targetSdk 37 or
        // later). An app targeting 36 or lower is granted it implicitly, yet on Android 17 its
        // request still opened the Nearby devices prompt, which took this screen's window focus,
        // and the start below only begins once this screen has focus.
        if (!isRoot &&
            af.shizuku.manager.adb.LocalNetworkConsent
                .enforced(this)
        ) {
            af.shizuku.manager.adb.LocalNetworkPermission
                .request(this)
        }
        binding.header.apply {
            headerIcon.setImageResource(if (isRoot) R.drawable.ic_root_24 else R.drawable.ic_adb_24)
            // Same seedKey as the originating Home card (StartRootViewHolder/StartAdbViewHolder)
            // so the shared-element transition into this screen doesn't snap the icon's
            // shape/color back to the static droplet default mid-animation.
            af.shizuku.manager.utils.IconStyleHelper.applyToCardIcon(
                headerIcon,
                headerIcon.drawable,
                if (isRoot) "home_start_root" else "home_start_adb",
            )
            headerIcon.transitionName = if (isRoot) "icon_root" else "icon_adb"
            headerTitle.setText(if (isRoot) R.string.home_root_title else R.string.home_adb_title)
        }

        binding.cancelButton.setOnClickListener { finish() }

        viewModel.output.observe(this) { result ->
            val output = result.data?.trim() ?: return@observe
            if (output.endsWith(Starter.serviceStartedMessage)) {
                HapticUtils.success(binding.root)
                if (!isFinishing) finish()
            } else if (result.status == Status.ERROR) {
                if (isFinishing || isDestroyed) return@observe
                binding.progressIndicator.visibility = View.GONE
                binding.cancelButton.visibility = View.GONE
                var message = 0
                when (result.error) {
                    is AdbKeyException -> message = R.string.adb_error_key_store
                    is NotRootedException -> message = R.string.start_with_root_failed
                    is SocketTimeoutException -> message = R.string.cannot_connect_port
                    is ConnectException -> message = R.string.cannot_connect_port
                    is SSLProtocolException -> message = R.string.adb_pair_required
                    is TimeoutException -> message = R.string.adb_error_timeout
                }
                val dialogMessage = if (message != 0) message else R.string.adb_error_generic
                val builder =
                    MaterialAlertDialogBuilder(this)
                        .setMessage(dialogMessage)
                        .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                        .setNegativeButton(R.string.starter_retry) { _, _ ->
                            binding.progressIndicator.visibility = View.VISIBLE
                            binding.cancelButton.visibility = View.VISIBLE
                            viewModel.retry()
                        }
                when (result.error) {
                    is SSLProtocolException -> {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
                            af.shizuku.manager.adb.AdbPairingClient
                                .isNativeAvailable()
                        ) {
                            builder.setNeutralButton(R.string.adb_pairing) { _, _ ->
                                startActivity(android.content.Intent(this, af.shizuku.manager.adb.AdbPairingTutorialActivity::class.java))
                                finish()
                            }
                        }
                    }
                    is NotRootedException -> {
                        if (af.shizuku.manager.ShizukuSettings
                                .isRootToAdbFallbackEnabled() &&
                            (
                                af.shizuku.manager.utils.EnvironmentUtils
                                    .isTlsSupported() ||
                                    af.shizuku.manager.utils.EnvironmentUtils
                                        .getAdbTcpPort() > 0
                            )
                        ) {
                            builder.setNeutralButton(R.string.home_wireless_adb_title) { _, _ ->
                                // Not finish() first: with no known port, start() shows the
                                // discovery dialog on this activity's fragment manager.
                                af.shizuku.manager.home.StartWirelessAdbViewHolder.start(
                                    this,
                                    lifecycleScope,
                                )
                            }
                        }
                    }
                    is ConnectException, is SocketTimeoutException -> {
                        builder.setNeutralButton(R.string.settings_developer_options) { _, _ ->
                            af.shizuku.manager.utils.SettingsPage.Developer.Options
                                .launch(this)
                            finish()
                        }
                    }
                }
                builder.show()
            }
            binding.text1.text = output
            binding.scrollView.post { binding.scrollView.scrollTo(0, Int.MAX_VALUE) }
        }

        viewModel.confirmUnanswered.observe(this) { pending ->
            if (!pending || isFinishing || isDestroyed) return@observe
            binding.progressIndicator.visibility = View.GONE
            binding.cancelButton.visibility = View.GONE
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.wadb_notification_auth_timed_out)
                .setPositiveButton(R.string.wadb_notification_attempt_now) { _, _ ->
                    binding.progressIndicator.visibility = View.VISIBLE
                    binding.cancelButton.visibility = View.VISIBLE
                    viewModel.confirmUnanswered()
                }.setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
        }

        viewModel.confirmChangedCert.observe(this) { state ->
            if (state == null || isFinishing || isDestroyed) return@observe
            binding.progressIndicator.visibility = View.GONE
            binding.cancelButton.visibility = View.GONE
            val fingerprint = state.seenPin.take(16).uppercase()
            val message =
                if (state.firstUse) {
                    getString(R.string.adb_first_cert_message, fingerprint)
                } else if (fingerprint.isNotEmpty()) {
                    getString(R.string.adb_changed_cert_message_with_fingerprint, fingerprint)
                } else {
                    getString(R.string.adb_changed_cert_message)
                }
            MaterialAlertDialogBuilder(this)
                .setTitle(if (state.firstUse) R.string.adb_first_cert_title else R.string.adb_changed_cert_title)
                .setMessage(message)
                .setPositiveButton(R.string.adb_changed_cert_use_new) { _, _ ->
                    binding.progressIndicator.visibility = View.VISIBLE
                    binding.cancelButton.visibility = View.VISIBLE
                    viewModel.confirmChangedCert()
                }.setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    private var hasStarted = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !hasStarted) {
            hasStarted = true
            // Launched through the exported alias means launched by another app: never connect
            // to a port it chose (see the manifest comment on ExternalStarterActivity).
            val external = intent.component?.className != StarterActivity::class.java.name
            val port = if (external) 0 else intent.getIntExtra(EXTRA_PORT, 0)
            // StarterActivity itself is not exported and no PendingIntent to it is mutable, so only
            // this app's own code can set the extra; the exported alias never counts as a gesture.
            val userGesture = UnansweredConfirmation.isUserGesture(external, intent.getBooleanExtra(EXTRA_USER_GESTURE, false))

            viewModel.start(
                intent.getBooleanExtra(EXTRA_IS_ROOT, false),
                intent.getBooleanExtra(EXTRA_IS_SYSTEM, false),
                port,
                userGesture,
            )
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val isRoot = intent.getBooleanExtra(EXTRA_IS_ROOT, false)
        val targetTitle = getString(if (isRoot) R.string.home_root_title else R.string.home_adb_title)
        supportActionBar?.title = ""
        toolbar?.title = ""
        binding.scrollView.setOnScrollChangeListener(
            androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                val trigger = binding.header.root.bottom - (toolbar?.height ?: 0)
                if (scrollY >= trigger) {
                    if (supportActionBar?.title.isNullOrEmpty()) {
                        supportActionBar?.title = targetTitle
                        toolbar?.title = targetTitle
                    }
                } else {
                    if (!supportActionBar?.title.isNullOrEmpty()) {
                        supportActionBar?.title = ""
                        toolbar?.title = ""
                    }
                }
                val alpha =
                    (
                        1f - (
                            scrollY.toFloat() / (
                                binding.header.root.height
                                    .coerceAtLeast(1) * 0.8f
                            )
                        )
                    ).coerceIn(0f, 1f)
                binding.header.root.alpha = alpha
            },
        )
    }

    companion object {
        const val EXTRA_IS_SYSTEM = "$EXTRA.IS_SYSTEM"
        const val EXTRA_IS_ROOT = "$EXTRA.IS_ROOT"
        const val EXTRA_PORT = "$EXTRA.PORT"

        /**
         * Set only on a start that follows from a tap on the Home card's Start button: its direct
         * launches, and the discovery dialog that tap opens (AdbDialogFragment.forUserGesture).
         * Such a start is itself the explicit gesture the unanswered-prompt guard asks for, so it
         * does not ask again. Never set it on a path another app can reach: the exported
         * start_service_via_wadb route, or a discovery dialog that route, a shortcut or onboarding
         * opened.
         */
        const val EXTRA_USER_GESTURE = "$EXTRA.USER_GESTURE"
    }
}

class ViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val appContext = getApplication<Application>().applicationContext

    private val sb = StringBuilder()
    private val _output = MutableLiveData<Resource<StringBuilder>>()

    val output = _output as LiveData<Resource<StringBuilder>>

    private val _confirmUnanswered = MutableLiveData(false)

    /** True while an ADB start is held for the user to confirm it (see [start]). */
    val confirmUnanswered = _confirmUnanswered as LiveData<Boolean>

    data class ChangedCertState(
        /** The SHA-256 pin seen from the changed certificate, if any. */
        val seenPin: String,
        val firstUse: Boolean = false,
    )

    private val _confirmChangedCert = MutableLiveData<ChangedCertState?>(null)

    /** Non-null while an ADB start is asking the user to confirm a changed adbd key. */
    val confirmChangedCert = _confirmChangedCert as LiveData<ChangedCertState?>

    private val handler =
        CoroutineExceptionHandler { _, throwable ->
            // No root on a root start is the user's device, not a bug; the screen already says so.
            // A start that never bound within 20 s (Starter.waitForBinder) is a device/ADB condition
            // the error dialog already explains with a retry; filing it made 3 Sentry groups of
            // 34 reports with no stack to act on (SHIZUKUPLUS-AM/B5/D2). Starter.kt records the
            // binder state as a breadcrumb and the log below keeps the detail.
            if (throwable is TimeoutException) {
                timber.log.Timber
                    .tag("StarterActivity")
                    .w(throwable, "Service did not connect in time")
            } else if (throwable !is CancellationException && throwable !is NotRootedException) {
                af.shizuku.telemetry.Telemetry
                    .captureException(throwable)
            }
            // Reset STARTING → STOPPED before update() so a failed start doesn't
            // leave the state machine stuck (update() preserves STARTING when binder is dead).
            if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) {
                ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPED)
            }
            ShizukuStateMachine.update()
            log(error = throwable)
        }

    private var started = false
    private val confirmation = UnansweredConfirmation()
    private var lastRoot = false
    private var lastSystem = false
    private var lastPort = 0
    private var lastUserGesture = false
    private var confirmedPin: String? = null

    fun start(
        root: Boolean,
        isSystem: Boolean,
        port: Int,
        userGesture: Boolean = false,
    ) {
        lastRoot = root
        lastSystem = isSystem
        lastPort = port
        lastUserGesture = userGesture
        if (userGesture) confirmation.confirm()
        if (!root && !isSystem && port !in 1..65535) {
            log(error = IllegalArgumentException("Invalid port value: $port. Port must be between 1 and 65535."))
            return
        }
        if (started) return
        // Not every route here is a fresh start gesture in the manager: MainActivity is exported
        // and turns its start_service_via_wadb extra into a launch of this screen, and a shortcut
        // or onboarding also open it. So once a
        // dialog has gone unanswered, an ADB start waits for the user to confirm here first —
        // the one-dialog-per-explicit-start rule background triggers already follow — unless
        // the launch was itself a tap in the manager (EXTRA_USER_GESTURE). It is a question, not
        // a failure: nothing was attempted, so no error and no stack trace.
        if (!confirmation.mayStart(adb = !root && !isSystem, unanswered = AdbAuthWait.isUnanswered())) {
            // A recreated activity calls start() again; the prompt is already pending.
            if (_confirmUnanswered.value != true) _confirmUnanswered.value = true
            return
        }
        started = true

        viewModelScope.launch(handler) {
            // In flight until the binder arrives or the wait for it gives up, so the tile does not
            // settle a start that has deployed the server and is only waiting for it to bind.
            AdbAuthWait.starts.track {
                if (root) {
                    startRoot()
                } else if (isSystem) {
                    startSys()
                } else {
                    try {
                        startAdbWithFallback(port, userGesture)
                    } catch (e: af.shizuku.manager.adb.AdbServerPinException) {
                        if (userGesture && e.seenPin != null && confirmedPin == null) {
                            // The user made this start by hand: ask before replacing the pin. A
                            // start without the gesture (exported intent, tile, boot, headless)
                            // is reported as a normal failure.
                            started = false
                            _confirmChangedCert.postValue(ChangedCertState(e.seenPin, e is af.shizuku.manager.adb.AdbServerPinMissingException))
                            return@launch
                        }
                        throw e
                    } catch (e: af.shizuku.manager.adb.AdbAuthPendingException) {
                        // Another start owns the authorisation dialog. Informational, not a failure:
                        // the generic handler would reset the owner's STARTING state to STOPPED and
                        // file a spurious Sentry report. Leave the owner's state and wait alone.
                        log(appContext.getString(af.shizuku.manager.R.string.wadb_notification_awaiting_auth) + "\n")
                        started = false
                        return@launch
                    } finally {
                        confirmedPin = null
                    }
                }
                Starter.waitForBinder({ log(it) })
                // Remember how this start worked, once it has: a failed attempt must not change it.
                if (root) {
                    af.shizuku.manager.ShizukuSettings
                        .setLastLaunchMode(af.shizuku.manager.ShizukuSettings.LaunchMethod.ROOT)
                } else if (!isSystem) {
                    af.shizuku.manager.ShizukuSettings
                        .setLastLaunchMode(af.shizuku.manager.ShizukuSettings.LaunchMethod.ADB)
                }
            }
        }
    }

    fun confirmUnanswered() {
        confirmation.confirm()
        _confirmUnanswered.value = false
        start(lastRoot, lastSystem, lastPort, lastUserGesture)
    }

    fun confirmChangedCert() {
        confirmedPin = _confirmChangedCert.value?.seenPin ?: return
        _confirmChangedCert.value = null
        start(lastRoot, lastSystem, lastPort, lastUserGesture)
    }

    fun retry() {
        started = false
        confirmation.confirm()
        confirmedPin = null
        sb.clear()
        _output.postValue(Resource.success(sb))
        start(lastRoot, lastSystem, lastPort, lastUserGesture)
    }

    /**
     * The ADB start on [port]; when nothing answers there, once more on the port the loopback
     * probe finds (the saved port is stale after a reboot or a pairing). The same gesture and
     * confirmed key apply to that second port: no key was offered on the first.
     */
    private suspend fun startAdbWithFallback(
        port: Int,
        userGesture: Boolean,
    ) {
        try {
            AdbStarter.startAdb(appContext, port, { log(it) }, userGesture = userGesture, confirmedPin = confirmedPin)
        } catch (e: Exception) {
            if (e !is ConnectException && e !is SocketTimeoutException) throw e
            log("\nPort $port did not respond. Probing fallback loopback ports...\n")
            val fallbackPort =
                withContext(Dispatchers.IO) {
                    af.shizuku.manager.adb.AdbPortProber
                        .findActiveLoopbackPort(appContext)
                }
            if (fallbackPort !in 1..65535 || fallbackPort == port) throw e
            log("Found active ADB port $fallbackPort — reconnecting...\n")
            lastPort = fallbackPort
            AdbStarter.startAdb(appContext, fallbackPort, { log(it) }, userGesture = userGesture, confirmedPin = confirmedPin)
        }
    }

    private suspend fun startSys() {
        if (!af.shizuku.manager.ShizukuSettings
                .isSamsungSystemUidEscalationEnabled()
        ) {
            log("Samsung System UID Escalation is disabled for security reasons.\n")
            log("Enable it in Developer Settings to use this experimental feature.\n\n")
            log("info: shizuku_starter exit with 1")
            return
        }

        log("Attempting Samsung System UID Escalation via FOTA agent...\n\n")

        withContext(Dispatchers.IO) {
            try {
                val intent =
                    android.content.Intent().apply {
                        setClassName("com.sdet.fotaagent", "com.sdet.fotaagent.Main")
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                appContext.startActivity(intent)

                val mIntent = android.content.Intent("com.sdet.fotaagent.intent.CP_FILE")
                mIntent.putExtra("CP_FILE", "/data")
                mIntent.putExtra(
                    "CP_LOC",
                    "; " + appContext.applicationInfo.nativeLibraryDir +
                        "/libshizuku.so" + "; am force-stop com.sdet.fotaagent",
                )
                kotlinx.coroutines.delay(1000)
                appContext.sendBroadcast(mIntent)
                log("FOTA command broadcast sent!\n\n")
                log("info: shizuku_starter exit with 0")
            } catch (e: Exception) {
                // com.sdet.fotaagent is a Samsung-specific system package this trick depends on -
                // startActivity throws ActivityNotFoundException uncaught on devices/ROMs that
                // don't ship it (SHIZUKUPLUS-73), even though this path is opt-in/experimental.
                log(error = e)
                log("Samsung System UID Escalation failed!\n")
            }
        }
    }

    private fun log(
        line: String? = null,
        error: Throwable? = null,
    ) {
        line?.let { sb.appendLine(it) }
        error?.let { sb.appendLine().appendLine(Log.getStackTraceString(it)) }
        if (error == null) {
            _output.postValue(Resource.success(sb))
        } else {
            _output.postValue(Resource.error(error, sb))
        }
    }

    private suspend fun startRoot() {
        log("Starting with root...\n")
        ShizukuSettings.recordStartTransport("root", 0)

        return withContext(Dispatchers.IO) {
            if (!Shell.getShell().isRoot) {
                // Try again just in case
                Shell.getCachedShell()?.close()

                if (!Shell.getShell().isRoot) {
                    Shell.getCachedShell()?.close()
                    // Each candidate in turn: an OEM su can exist and even run yet refuse apps
                    // ("Permission denied" from a Moto /product/bin/su, #669), which used to end
                    // the attempt before Magisk's su was ever asked.
                    for (fallbackSu in af.shizuku.manager.utils.EnvironmentUtils
                        .findSuBinaries()) {
                        log("Standard root shell unavailable; trying direct su binary ($fallbackSu)...\n")
                        val proc =
                            try {
                                ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
                                ProcessBuilder(fallbackSu, "-c", Starter.internalCommand)
                                    .redirectErrorStream(true)
                                    .start()
                            } catch (e: java.io.IOException) {
                                log("Can't run $fallbackSu: ${e.message}\n")
                                continue
                            }
                        try {
                            proc.inputStream.bufferedReader().useLines { lines ->
                                lines.forEach { log(it) }
                            }
                            if (proc.waitFor() == 0) {
                                ShizukuStateMachine.update()
                                ManagerActivityLog.log(appContext, "Service started via root ($fallbackSu)")
                                if (ShizukuSettings.isOnDeviceAdbTcpEnabled() ||
                                    (
                                        ShizukuSettings.getTcpMode() &&
                                            !af.shizuku.manager.utils.NetworkTrust
                                                .shouldBlockTcp(appContext)
                                    )
                                ) {
                                    val tcpPort = ShizukuSettings.getTcpPort().takeIf { it in 1..65535 } ?: 5555
                                    af.shizuku.manager.service.AdbProxyService
                                        .enableAdbTcp(tcpPort)
                                }
                                return@withContext
                            }
                        } catch (e: Exception) {
                            log("Direct su binary fallback failed: ${e.message}\n")
                        }
                    }
                    throw NotRootedException()
                }
            }

            ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
            suspendCancellableCoroutine { cont ->
                Shell
                    .cmd(Starter.internalCommand)
                    .to(
                        object : CallbackList<String?>() {
                            override fun onAddElement(s: String?) {
                                s?.let { log(it) }
                            }
                        },
                    ).submit {
                        if (cont.isActive) {
                            if (it.isSuccess) {
                                ShizukuStateMachine.update()
                                ManagerActivityLog.log(appContext, "Service started via root")
                                if (ShizukuSettings.isOnDeviceAdbTcpEnabled() ||
                                    (
                                        ShizukuSettings.getTcpMode() &&
                                            !af.shizuku.manager.utils.NetworkTrust
                                                .shouldBlockTcp(appContext)
                                    )
                                ) {
                                    val tcpPort = ShizukuSettings.getTcpPort().takeIf { it in 1..65535 } ?: 5555
                                    af.shizuku.manager.service.AdbProxyService
                                        .enableAdbTcp(tcpPort)
                                }
                                cont.resume(Unit)
                            } else {
                                cont.resumeWithException(Exception("Failed to start with root"))
                            }
                        }
                    }
            }
        }
    }
}
