package af.shizuku.manager.settings

import af.shizuku.core.ui.AppBarActivity
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.adb.LocalNetworkPermission
import af.shizuku.manager.database.RootCompatHelper
import af.shizuku.manager.databinding.ActivityServiceDoctorBinding
import af.shizuku.manager.databinding.ItemDoctorCheckBinding
import af.shizuku.manager.doctor.ServiceDoctor
import af.shizuku.manager.doctor.WalletRepair
import af.shizuku.manager.home.tryEnableAccessibilityAutomatically
import af.shizuku.manager.ktx.overrideAppCloseTransition
import af.shizuku.manager.ktx.themeColor
import af.shizuku.manager.utils.DeviceOptimizer
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.MotionUtils.applySpringTouch
import af.shizuku.manager.utils.SettingsHelper
import af.shizuku.manager.utils.SettingsPage
import af.shizuku.manager.utils.UsbModeGuard
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import timber.log.Timber

class ServiceDoctorActivity : AppBarActivity() {
    private lateinit var binding: ActivityServiceDoctorBinding
    private lateinit var checkListAdapter: CheckListAdapter
    private lateinit var tipsTextView: TextView

    // A fix that throws (a dead or foreign server mid-call) logs and leaves the screen up.
    private val serviceScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main +
                kotlinx.coroutines.CoroutineExceptionHandler { _, t -> timber.log.Timber.w(t, "Service Doctor fix failed") },
        )

    private val batteryOptimizationListener =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            runDiagnostics()
        }

    private val localNetworkPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            runDiagnostics()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityServiceDoctorBinding.inflate(layoutInflater, rootView, true)
        supportActionBar?.setDisplayHomeAsUpEnabled(
            !af.shizuku.manager.widget.FloatingNavBar
                .isTopLevel(this),
        )

        tipsTextView = binding.tipsText

        binding.btnRerun.applySpringTouch()
        binding.btnRerun.setOnClickListener {
            HapticUtils.segmentTick(it)
            runDiagnostics()
        }

        binding.btnAutoHeal.applySpringTouch()
        binding.btnAutoHeal.setOnClickListener {
            HapticUtils.tap(it)
            chooseFixes()
        }

        binding.switchAdaptiveAutoHeal.isChecked = ShizukuSettings.isAdaptiveDoctorAutoHealEnabled()
        binding.switchAdaptiveAutoHeal.setOnCheckedChangeListener { view, isChecked ->
            if (isChecked) HapticUtils.toggleOn(view) else HapticUtils.toggleOff(view)
            ShizukuSettings.setAdaptiveDoctorAutoHealEnabled(isChecked)
            binding.switchHealPairingHelper.isEnabled = isChecked
            binding.switchReportFailedFixes.isEnabled = isChecked
            if (!isChecked) {
                af.shizuku.manager.utils.ShizukuIssues
                    .clear(applicationContext, af.shizuku.manager.utils.ShizukuIssues.KEY_DOCTOR)
            }
        }

        // Only meaningful while background self-healing runs.
        binding.switchHealPairingHelper.isEnabled = binding.switchAdaptiveAutoHeal.isChecked
        binding.switchReportFailedFixes.isEnabled = binding.switchAdaptiveAutoHeal.isChecked

        binding.switchHealPairingHelper.isChecked = ShizukuSettings.isDoctorHealPairingHelperEnabled()
        binding.switchHealPairingHelper.setOnCheckedChangeListener { view, isChecked ->
            if (isChecked) HapticUtils.toggleOn(view) else HapticUtils.toggleOff(view)
            ShizukuSettings.setDoctorHealPairingHelperEnabled(isChecked)
        }

        binding.switchReportFailedFixes.isChecked = ShizukuSettings.isDoctorReportFailedFixesEnabled()
        binding.switchReportFailedFixes.setOnCheckedChangeListener { view, isChecked ->
            if (isChecked) HapticUtils.toggleOn(view) else HapticUtils.toggleOff(view)
            ShizukuSettings.setDoctorReportFailedFixesEnabled(isChecked)
            if (!isChecked) {
                af.shizuku.manager.utils.ShizukuIssues
                    .clear(applicationContext, af.shizuku.manager.utils.ShizukuIssues.KEY_DOCTOR)
            }
        }

        binding.rowHelperNotifications.setOnClickListener {
            HapticUtils.tap(it)
            pickHelperNotifications()
        }

        binding.checkList.clipToPadding = false
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            view.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        listOf(binding.cardSummary, binding.cardAdaptiveHeal, binding.cardTips)
            .forEach {
                af.shizuku.manager.utils.CardBorder
                    .apply(it)
            }

        binding.checkList.layoutManager = LinearLayoutManager(this)
        checkListAdapter = CheckListAdapter()
        binding.checkList.adapter = checkListAdapter

        runDiagnostics()
    }

    override fun onResume() {
        super.onResume()
        // Also settable from Behavior › Notifications.
        showHelperNotificationsLevel()
        // A reported failed fix is what brought the user here; the list below now shows it.
        af.shizuku.manager.utils.ShizukuIssues
            .clear(applicationContext, af.shizuku.manager.utils.ShizukuIssues.KEY_DOCTOR)
    }

    private fun showHelperNotificationsLevel() {
        val values = resources.getStringArray(R.array.helper_notifications_values)
        val index = values.indexOf(ShizukuSettings.getHelperNotificationLevel()).coerceAtLeast(0)
        binding.textHelperNotifications.text = resources.getStringArray(R.array.helper_notifications)[index]
    }

    private fun pickHelperNotifications() {
        val values = resources.getStringArray(R.array.helper_notifications_values)
        val checked = values.indexOf(ShizukuSettings.getHelperNotificationLevel()).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_helper_notifications)
            .setSingleChoiceItems(R.array.helper_notifications, checked) { dialog, which ->
                ShizukuSettings.setHelperNotificationLevel(values[which])
                af.shizuku.manager.utils.ShizukuIssues
                    .render(applicationContext)
                showHelperNotificationsLevel()
                dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun finish() {
        super.finish()
        overrideAppCloseTransition()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    /** Sets a secure setting to 0 (needs WRITE_SECURE_SETTINGS) and confirms it stuck. */
    private fun trySecureSettingOff(key: String): Boolean {
        if (!SettingsHelper.hasWriteSecureSettings(this)) return false
        return runCatching {
            android.provider.Settings.Secure
                .putInt(contentResolver, key, 0)
            android.provider.Settings.Secure
                .getInt(contentResolver, key, 1) == 0
        }.getOrDefault(false)
    }

    private fun createFixAction(item: ServiceDoctor.CheckItem): (() -> Unit)? {
        // The Wallet & Messages repair can also be run by hand when nothing is detected, and the
        // background command limit is no problem of ours but still has a fix.
        if (item.ok && !item.canAutoFix && item.id != "wallet_integrity") return null
        return when (item.id) {
            "battery_optimization" -> {
                {
                    serviceScope.launch {
                        if (DeviceOptimizer.protectSelf(this@ServiceDoctorActivity)) {
                            Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_fix_applied, Toast.LENGTH_SHORT).show()
                            runDiagnostics()
                        } else if (EnvironmentUtils.isSamsung()) {
                            DeviceOptimizer.snoozeNag(7)
                            SettingsPage.Samsung.BackgroundUsageLimits.launch(this@ServiceDoctorActivity)
                        } else {
                            SettingsHelper.requestIgnoreBatteryOptimizations(this@ServiceDoctorActivity, batteryOptimizationListener)
                        }
                    }
                }
            }
            "wireless_adb" -> {
                {
                    if (SettingsHelper.hasWriteSecureSettings(this)) {
                        serviceScope.launch {
                            withContext(Dispatchers.IO) {
                                SettingsHelper.putGlobalSafely(this@ServiceDoctorActivity, android.provider.Settings.Global.ADB_ENABLED, 1)
                                SettingsHelper.putGlobalSafely(this@ServiceDoctorActivity, "adb_wifi_enabled", 1)
                            }
                            Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_fix_applied, Toast.LENGTH_SHORT).show()
                            runDiagnostics()
                        }
                    } else {
                        SettingsPage.Developer.WirelessDebugging.launch(this)
                    }
                }
            }
            "local_network" -> {
                {
                    val perm = LocalNetworkPermission.required()
                    if (perm != null) {
                        serviceScope.launch {
                            if (DeviceOptimizer.grantSelf(this@ServiceDoctorActivity, perm)) {
                                Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_fix_applied, Toast.LENGTH_SHORT).show()
                                runDiagnostics()
                            } else {
                                localNetworkPermissionLauncher.launch(perm)
                            }
                        }
                    }
                }
            }
            "shizuku_server" -> {
                {
                    Toast.makeText(this, R.string.doctor_fix_starting, Toast.LENGTH_SHORT).show()
                    af.shizuku.manager.receiver.ShizukuReceiverStarter
                        .start(this, forceStart = true)
                    serviceScope.launch {
                        delay(4000)
                        runDiagnostics()
                    }
                }
            }
            "secure_settings" -> {
                {
                    SettingsHelper.promptWriteSecureSettings(this)
                    runDiagnostics()
                }
            }
            "accessibility_service" -> {
                {
                    serviceScope.launch {
                        val ok = withContext(Dispatchers.IO) { tryEnableAccessibilityAutomatically() }
                        if (ok) {
                            Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_fix_applied, Toast.LENGTH_SHORT).show()
                            runDiagnostics()
                        } else {
                            SettingsPage.Accessibility.launch(this@ServiceDoctorActivity)
                        }
                    }
                }
            }
            "device_hardening" -> {
                {
                    serviceScope.launch {
                        DeviceOptimizer.applyFixes(this@ServiceDoctorActivity)
                        runDiagnostics()
                    }
                }
            }
            "wallet_integrity" -> {
                { showWalletFixDialog() }
            }
            UsbModeGuard.ID -> {
                { showUsbModeDialog() }
            }
            "xiaomi_adb" -> {
                { SettingsPage.Developer.Options.launch(this) }
            }
            "xiaomi_autostart" -> {
                { SettingsPage.Xiaomi.BatterySettings.launch(this) }
            }
            "oppo_permission" -> {
                { SettingsPage.Developer.Options.launch(this) }
            }
            "oppo_battery" -> {
                { SettingsPage.Oppo.BatterySettings.launch(this) }
            }
            "tcl_autostart" -> {
                { SettingsPage.TCL.AutoStart.launch(this) }
            }
            // Samsung's own switch: writing its settings key doesn't turn the feature off.
            "samsung_autoblocker", "samsung_max_restrictions" -> {
                { SettingsPage.Samsung.AutoBlocker.launch(this) }
            }
            "background_limits" -> {
                {
                    SettingsHelper.requestIgnoreBatteryOptimizations(this, batteryOptimizationListener)
                }
            }
            "phantom_process" -> {
                {
                    serviceScope.launch {
                        try {
                            if (Shizuku.pingBinder()) {
                                val lifted = withContext(Dispatchers.IO) { DeviceOptimizer.liftPhantomLimit() }
                                withContext(Dispatchers.Main) {
                                    val msg = if (lifted) R.string.service_doctor_fix_phantom_attempted_v2 else R.string.service_doctor_fix_blocked_generic
                                    Toast.makeText(this@ServiceDoctorActivity, msg, Toast.LENGTH_SHORT).show()
                                    runDiagnostics()
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(this@ServiceDoctorActivity, R.string.service_doctor_fix_requires_service, Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (e: Exception) {
                            val isNullProcess = e is IllegalStateException && e.message?.contains("null remote process") == true
                            Timber.w(e, "Phantom process fix failed")
                            withContext(Dispatchers.Main) {
                                val msg =
                                    if (isNullProcess && EnvironmentUtils.isSamsung()) {
                                        getString(R.string.service_doctor_fix_blocked_samsung)
                                    } else if (isNullProcess) {
                                        getString(R.string.service_doctor_fix_blocked_generic)
                                    } else {
                                        getString(R.string.service_doctor_fix_failed, e.message)
                                    }
                                Toast.makeText(this@ServiceDoctorActivity, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
            // A check with a repair of its own always gets its button, listed above or not.
            else ->
                item.manualAction?.let { open -> { open(this) } }
                    ?: item.autoFix?.takeIf { item.canAutoFix }?.let { fix -> { runFix(item.id, fix) } }
        }
    }

    private fun runFix(
        id: String,
        fix: suspend (Context) -> Boolean,
    ) {
        setBusy(true)
        serviceScope.launch {
            val fixed =
                try {
                    withContext(Dispatchers.IO) { fix(applicationContext) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Service Doctor: the fix for $id failed")
                    false
                } finally {
                    setBusy(false)
                }
            Toast.makeText(this@ServiceDoctorActivity, if (fixed) R.string.doctor_fix_applied else R.string.doctor_fix_not_applied, Toast.LENGTH_SHORT).show()
            runDiagnostics()
        }
    }

    /** Changing the default USB mode is the user's call: explain it, and offer to keep it. */
    private fun showUsbModeDialog() {
        val canFix = DeviceOptimizer.hasPrivilegedShell()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.doctor_check_usb_mode)
            .setMessage(if (canFix) R.string.usb_mode_fix_message else R.string.usb_mode_manual_message)
            .setPositiveButton(if (canFix) R.string.doctor_button_fix else R.string.usb_mode_open_settings) { _, _ ->
                if (canFix) fixUsbMode() else SettingsPage.Developer.HighlightDefaultUsbMode.launch(this)
            }.setNeutralButton(R.string.usb_mode_keep) { _, _ ->
                UsbModeGuard.keep(applicationContext)
                runDiagnostics()
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun fixUsbMode() {
        setBusy(true)
        Toast.makeText(this, R.string.usb_mode_fixing, Toast.LENGTH_SHORT).show()
        serviceScope.launch {
            val fixed =
                try {
                    // The fix can stop the service and then restarts it, so leaving this screen mustn't cut it short.
                    withContext(Dispatchers.IO + NonCancellable) { UsbModeGuard.fix(applicationContext) }
                } finally {
                    setBusy(false)
                }
            // The screen may be gone by now; its messages go with it.
            ensureActive()
            if (fixed) {
                Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_fix_applied, Toast.LENGTH_SHORT).show()
            } else {
                SettingsPage.Developer.HighlightDefaultUsbMode.launch(this@ServiceDoctorActivity)
            }
            runDiagnostics()
        }
    }

    private fun showWalletFixDialog() {
        serviceScope.launch {
            val options = WalletRepair.options(withContext(Dispatchers.IO) { WalletRepair.scan() })
            val checked = options.map { it.checked }.toBooleanArray()
            val labels = options.map { getString(it.step.labelRes) }.toTypedArray()
            MaterialAlertDialogBuilder(this@ServiceDoctorActivity)
                .setTitle(R.string.wallet_repair_title)
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton(R.string.doctor_button_run) { _, _ ->
                    val steps = options.filterIndexed { i, _ -> checked[i] }.map { it.step }.toSet()
                    if (steps.isNotEmpty()) runWalletRepair(steps)
                }.setNeutralButton(R.string.wallet_repair_learn_more) { _, _ ->
                    af.shizuku.manager.knowledgebase.KnowledgebaseHelper
                        .show(this@ServiceDoctorActivity, af.shizuku.manager.knowledgebase.KnowledgebaseRegistry.TOPIC_ROOT_COMPAT)
                }.setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** The split button's main half: the steps the checklist would start with, without asking. */
    private fun quickWalletRepair() {
        serviceScope.launch {
            val options = WalletRepair.options(withContext(Dispatchers.IO) { WalletRepair.scan() })
            // Clearing Wallet signs the user out, so it only ever runs from the checklist.
            val steps = options.filter { it.checked && it.step != WalletRepair.Step.CLEAR_WALLET }.map { it.step }.toSet()
            if (steps.isEmpty()) showWalletFixDialog() else runWalletRepair(steps)
        }
    }

    private fun runWalletRepair(steps: Set<WalletRepair.Step>) {
        setBusy(true)
        serviceScope.launch {
            val result =
                try {
                    WalletRepair.run(this@ServiceDoctorActivity, steps)
                } finally {
                    setBusy(false)
                }
            val lines =
                buildList {
                    when (result.suFilesRemoved) {
                        true -> add(getString(R.string.wallet_result_su_removed))
                        false -> add(getString(R.string.doctor_fix_wallet_failed) + "\n" + RootCompatHelper.ADB_CLEANUP_COMMAND)
                        null -> {}
                    }
                    when (result.integrity) {
                        RootCompatHelper.WalletRefreshResult.CACHE_CLEARED_ROOT -> add(getString(R.string.doctor_fix_wallet_success_v2))
                        RootCompatHelper.WalletRefreshResult.WALLET_CLEARED_PROCESSES_KILLED -> add(getString(R.string.doctor_fix_wallet_success_adb_mode_v2))
                        RootCompatHelper.WalletRefreshResult.FORCE_STOPPED_ONLY -> add(getString(R.string.doctor_fix_wallet_success_no_shizuku_v2))
                        null -> {}
                    }
                    when (result.rcsRestarted) {
                        true -> add(getString(R.string.wallet_result_rcs_restarted))
                        false -> add(getString(R.string.wallet_result_rcs_needs_service))
                        null -> {}
                    }
                    if (isEmpty()) add(getString(R.string.doctor_fix_applied))
                }
            MaterialAlertDialogBuilder(this@ServiceDoctorActivity)
                .setTitle(R.string.wallet_repair_title)
                .setMessage(lines.joinToString("\n\n"))
                .setPositiveButton(R.string.doctor_action_open_wallet) { _, _ ->
                    runCatching {
                        packageManager.getLaunchIntentForPackage("com.google.android.apps.walletnfcrel")?.let(::startActivity)
                    }
                }.apply {
                    if (result.suFilesRemoved == false) {
                        setNeutralButton(R.string.doctor_action_copy_adb_cmd) { _, _ ->
                            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("ADB Cleanup", RootCompatHelper.ADB_CLEANUP_COMMAND))
                            Toast.makeText(this@ServiceDoctorActivity, R.string.doctor_adb_cmd_copied, Toast.LENGTH_SHORT).show()
                        }
                    } else if (result.integrity != null && result.integrity != RootCompatHelper.WalletRefreshResult.CACHE_CLEARED_ROOT) {
                        setNeutralButton(R.string.doctor_action_clear_gms_cache) { _, _ ->
                            runCatching {
                                startActivity(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(android.net.Uri.parse("package:com.google.android.gms")),
                                )
                            }.onFailure { Timber.w(it, "Could not open GMS settings") }
                        }
                    }
                }.setNegativeButton(android.R.string.ok, null)
                .setOnDismissListener { runDiagnostics() }
                .show()
        }
    }

    /** Shows the expressive loading indicator, when that preview is on, while [busy]. */
    private fun setBusy(busy: Boolean) {
        val frame = binding.scanLoading
        if (!ShizukuSettings.isExpressiveControlsPreviewEnabled()) {
            frame.visibility = View.GONE
            return
        }
        if (busy && frame.childCount == 0) {
            frame.addView(
                com.google.android.material.loadingindicator
                    .LoadingIndicator(this),
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.CENTER,
                ),
            )
        }
        frame.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun runDiagnostics() {
        setBusy(true)
        serviceScope.launch {
            val diag =
                try {
                    withContext(Dispatchers.IO) { ServiceDoctor.runFullDiagnostics(this@ServiceDoctorActivity) }
                } finally {
                    setBusy(false)
                }
            lastDiagnostics = diag
            val checks =
                diag.checks.map { item ->
                    DoctorCheck(
                        title = item.title,
                        status = item.status,
                        ok = item.ok,
                        onFix = createFixAction(item),
                        topicId = item.id,
                        lead = listOfNotNull("**${item.title}** — ${item.status}", item.tip?.takeIf { it.isNotBlank() }).joinToString("\n\n"),
                        actionLabelRes = item.actionLabelRes ?: R.string.doctor_button_fix,
                        isOptional = item.optional,
                        onQuickFix = if (item.id == "wallet_integrity") ({ quickWalletRepair() }) else null,
                    )
                }

            checkListAdapter.submitList(checks)

            val issueCount = diag.issuesCount
            val fixableCount = checks.count { !it.ok && !it.isOptional && it.onFix != null }

            if (fixableCount > 0) {
                binding.autoFixContainer.visibility = View.VISIBLE
                binding.btnAutoHeal.text = getString(R.string.doctor_action_auto_fix_all)
                binding.btnAutoHeal.isEnabled = true
            } else {
                binding.autoFixContainer.visibility = View.GONE
            }

            if (issueCount == 0) {
                binding.summaryTitle.text = getString(R.string.doctor_summary_healthy_title)
                binding.summarySubtitle.text = getString(R.string.doctor_summary_healthy_subtitle_v2)
                binding.summaryIcon.setImageResource(R.drawable.ic_server_ok_24)
                binding.summaryIcon.imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(themeColor(com.google.android.material.R.attr.colorTertiary))
            } else {
                binding.summaryTitle.text = getString(R.string.doctor_summary_issues_title, issueCount)
                binding.summarySubtitle.text = getString(R.string.doctor_summary_issues_subtitle)
                binding.summaryIcon.setImageResource(R.drawable.ic_server_error_24)
                binding.summaryIcon.imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(themeColor(android.R.attr.colorError))
            }

            if (diag.tips.isEmpty()) {
                tipsTextView.text = getString(R.string.doctor_system_well_configured_v2)
            } else {
                tipsTextView.text = diag.tips.joinToString("\n\n")
            }
        }
    }

    private var lastDiagnostics: ServiceDoctor.DiagnosticResult? = null

    /**
     * "Fix all" lists the repairs it would run, each with a checkbox, so the user decides. What
     * they uncheck is remembered here and by background self-healing.
     */
    private fun chooseFixes() {
        val fixable = lastDiagnostics?.let { ServiceDoctor.fixableChecks(it) }.orEmpty()
        if (fixable.isEmpty()) {
            performAutoHeal(null)
            return
        }
        val excluded = ServiceDoctor.excludedFixes()
        val pad = (20 * resources.displayMetrics.density).toInt()
        val boxes =
            fixable.map { check ->
                com.google.android.material.checkbox.MaterialCheckBox(this).apply {
                    text = check.title
                    isChecked = check.id !in excluded
                }
            }
        val content =
            android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(
                    android.widget.TextView(context).apply {
                        setText(R.string.doctor_fix_choose_message)
                        setPadding(0, 0, 0, pad / 2)
                    },
                )
                boxes.forEach { addView(it) }
            }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.doctor_fix_choose_title)
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.doctor_fix_choose_positive) { _, _ ->
                val picked =
                    fixable
                        .zip(boxes)
                        .filter { (_, box) -> box.isChecked }
                        .map { it.first.id }
                        .toSet()
                // Keep earlier choices for repairs not on screen now; update the ones shown.
                ServiceDoctor.setExcludedFixes(excluded - fixable.map { it.id }.toSet() + (fixable.map { it.id }.toSet() - picked))
                if (picked.isNotEmpty()) performAutoHeal(picked)
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun performAutoHeal(only: Set<String>?) {
        binding.btnAutoHeal.isEnabled = false
        binding.btnAutoHeal.text = getString(R.string.doctor_action_auto_fix_all_running)
        binding.autoFixProgress.visibility = View.VISIBLE

        serviceScope.launch {
            val report = ServiceDoctor.autoHeal(this@ServiceDoctorActivity, tapped = true, only = only)
            withContext(Dispatchers.Main) {
                binding.autoFixProgress.visibility = View.GONE
                HapticUtils.success(binding.btnAutoHeal)
                val msg =
                    if (report.resolvedCount > 0) {
                        getString(R.string.doctor_auto_heal_complete, report.resolvedCount)
                    } else {
                        getString(R.string.doctor_auto_heal_no_issues)
                    }
                Toast.makeText(this@ServiceDoctorActivity, msg, Toast.LENGTH_SHORT).show()
                runDiagnostics()
            }
        }
    }

    private data class DoctorCheck(
        val title: String,
        val status: String,
        val ok: Boolean,
        val onFix: (() -> Unit)? = null,
        val topicId: String? = null,
        /** What this check found on this device, shown above the general help. */
        val lead: String? = null,
        val actionLabelRes: Int = R.string.doctor_button_fix,
        val isOptional: Boolean = false,
        /** With the expressive preview on, a split button runs this and keeps [onFix] in its menu. */
        val onQuickFix: (() -> Unit)? = null,
    )

    private inner class CheckListAdapter : RecyclerView.Adapter<CheckViewHolder>() {
        private var items = emptyList<DoctorCheck>()

        fun submitList(newItems: List<DoctorCheck>) {
            val diff =
                DiffUtil.calculateDiff(
                    object : DiffUtil.Callback() {
                        override fun getOldListSize() = items.size

                        override fun getNewListSize() = newItems.size

                        override fun areItemsTheSame(
                            o: Int,
                            n: Int,
                        ) = items[o].title == newItems[n].title

                        override fun areContentsTheSame(
                            o: Int,
                            n: Int,
                        ) = items[o] == newItems[n]
                    },
                )
            items = newItems
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): CheckViewHolder = CheckViewHolder(ItemDoctorCheckBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(
            holder: CheckViewHolder,
            position: Int,
        ) {
            val check = items[position]
            af.shizuku.manager.utils.CardBorder
                .apply(holder.binding.root)
            val context = holder.itemView.context
            holder.binding.title.text = check.title
            holder.binding.status.text = check.status
            if (check.ok) {
                holder.binding.icon.setImageResource(R.drawable.ic_server_ok_24)
                holder.binding.icon.imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(context.themeColor(com.google.android.material.R.attr.colorTertiary))
            } else if (check.isOptional) {
                holder.binding.icon.setImageResource(R.drawable.ic_info_24)
                holder.binding.icon.imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(context.themeColor(com.google.android.material.R.attr.colorOutline))
            } else {
                holder.binding.icon.setImageResource(R.drawable.ic_server_error_24)
                holder.binding.icon.imageTintList =
                    android.content.res.ColorStateList
                        .valueOf(context.themeColor(android.R.attr.colorError))
            }

            holder.itemView.setOnClickListener {
                af.shizuku.manager.utils.HapticUtils
                    .tap(it)
                af.shizuku.manager.knowledgebase.KnowledgebaseHelper
                    .showForCheck(context, check.topicId, check.lead)
            }

            val split = check.onFix != null && check.onQuickFix != null && ShizukuSettings.isExpressiveControlsPreviewEnabled()
            holder.binding.splitFix.visibility = if (split) View.VISIBLE else View.GONE
            if (split) {
                holder.binding.btnFix.visibility = View.GONE
                holder.binding.splitFixRun.setText(check.actionLabelRes)
                holder.binding.splitFixRun.setOnClickListener { check.onQuickFix.invoke() }
                holder.binding.splitFixMenu.isChecked = false
                holder.binding.splitFixMenu.setOnClickListener { anchor ->
                    val popup = androidx.appcompat.widget.PopupMenu(context, anchor)
                    popup.menu.add(0, 1, 0, R.string.doctor_split_choose_steps)
                    popup.menu.add(0, 2, 1, R.string.wallet_repair_learn_more)
                    popup.setOnMenuItemClickListener { menuItem ->
                        when (menuItem.itemId) {
                            1 -> check.onFix.invoke()
                            else ->
                                af.shizuku.manager.knowledgebase.KnowledgebaseHelper
                                    .showForCheck(context, check.topicId, check.lead)
                        }
                        true
                    }
                    // The chevron flips while the menu is open, like the M3 split button.
                    popup.setOnDismissListener { holder.binding.splitFixMenu.isChecked = false }
                    popup.show()
                }
            } else if (check.onFix != null) {
                holder.binding.btnFix.visibility = View.VISIBLE
                holder.binding.btnFix.setText(check.actionLabelRes)
                holder.binding.btnFix.setOnClickListener { check.onFix.invoke() }
            } else {
                holder.binding.btnFix.visibility = View.GONE
            }
        }

        override fun getItemCount() = items.size
    }

    private class CheckViewHolder(
        val binding: ItemDoctorCheckBinding,
    ) : RecyclerView.ViewHolder(binding.root)
}
