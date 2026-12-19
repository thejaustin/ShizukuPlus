package af.shizuku.manager.home

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.databinding.HomeItemContainerBinding
import af.shizuku.manager.databinding.HomeStartAdaptiveBinding
import af.shizuku.manager.model.ServiceStatus
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.IconStyleHelper
import android.app.Activity
import android.content.Context
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import rikka.core.content.asActivity
import rikka.recyclerview.BaseViewHolder
import rikka.recyclerview.BaseViewHolder.Creator

/**
 * The one "Start Shizuku+" card. It offers the ways that can work on this device: the primary
 * button is the recommended one, the others sit in the chevron menu. The wireless debugging flows
 * (pairing, guide, dialogs) are the existing ones, reached through [StartWirelessAdbViewHolder].
 */
class StartAdaptiveViewHolder(
    private val binding: HomeStartAdaptiveBinding,
    private val containerBinding: HomeItemContainerBinding,
    private val scope: CoroutineScope,
    private val homeModel: HomeViewModel,
) : BaseViewHolder<ServiceStatus?>(containerBinding.root) {
    companion object {
        fun creator(
            scope: CoroutineScope,
            homeModel: HomeViewModel,
        ): Creator<ServiceStatus?> =
            Creator { inflater: LayoutInflater, parent: ViewGroup? ->
                val outer = HomeItemContainerBinding.inflate(inflater, parent, false)
                val inner = HomeStartAdaptiveBinding.inflate(inflater, outer.cardContent, true)
                StartAdaptiveViewHolder(inner, outer, scope, homeModel)
            }

        /** What this device can do right now, by the Home card's rules. */
        fun availableMethods(): Set<StartMethod> {
            val set = mutableSetOf(StartMethod.COMPUTER)
            if (EnvironmentUtils.isRooted() || ShizukuSettings.isSamsungSystemUidEscalationEnabled()) {
                set += StartMethod.ROOT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || EnvironmentUtils.getAdbTcpPort() > 0) {
                set += StartMethod.WIRELESS_ADB
            }
            return set
        }

        /** The method the primary button runs: a usable pinned choice, else last used, else root, else wireless. */
        fun recommendedMethod(available: Set<StartMethod>): StartMethod? {
            val lastUsed = StartPlanner.lastUsedOf(ShizukuSettings.getLastLaunchMode())
            val pinned = StartPlanner.preferenceOf(ShizukuSettings.getPreferredStartMethod())
            if (pinned != null && pinned in available) return pinned
            return StartPlanner.recommended(lastUsed, available)
        }

        fun nameOf(
            context: Context,
            method: StartMethod,
        ): String =
            context.getString(
                when (method) {
                    StartMethod.ROOT -> R.string.start_method_root
                    StartMethod.WIRELESS_ADB -> R.string.start_method_wadb
                    StartMethod.COMPUTER -> R.string.start_method_adb
                },
            )

        fun unavailableReason(
            context: Context,
            method: StartMethod,
        ): String? =
            when (method) {
                StartMethod.ROOT -> context.getString(R.string.start_method_root_unavailable)
                StartMethod.WIRELESS_ADB -> context.getString(R.string.start_method_wadb_unavailable)
                StartMethod.COMPUTER -> null
            }
    }

    private val originalIcon = binding.icon.drawable
    private var primary: StartMethod? = null

    init {
        HomeEditMode.bindCardGestures(containerBinding, this)
        binding.splitStartRun.setOnClickListener { v ->
            HapticUtils.tap(v)
            primary?.let { run(it) } ?: run(StartMethod.COMPUTER)
        }
        binding.splitStartMenu.setOnClickListener { anchor -> showMenu(anchor) }
        binding.usingComputer.setOnClickListener { run(StartMethod.COMPUTER) }
    }

    private fun run(method: StartMethod) {
        val activity = context.asActivity<Activity>() ?: return
        when (method) {
            StartMethod.ROOT -> StartRootViewHolder.startRoot(activity, binding.icon)
            StartMethod.WIRELESS_ADB -> StartWirelessAdbViewHolder.runStart(context, scope, homeModel, binding.icon)
            StartMethod.COMPUTER -> StartAdbViewHolder.showViewCommandDialog(activity)
        }
    }

    /** Impossible methods only appear when the developer option is on, and then ask before trying. */
    private fun runWithConfirm(
        method: StartMethod,
        available: Set<StartMethod>,
    ) {
        val reason = if (method in available) null else unavailableReason(context, method)
        if (reason == null) {
            run(method)
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.start_method_try_anyway_title, nameOf(context, method)))
            .setMessage(context.getString(R.string.start_method_try_anyway_message, reason))
            .setPositiveButton(R.string.start_method_try_anyway_button) { _, _ -> run(method) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showMenu(anchor: View) {
        val available = availableMethods()
        val others = StartPlanner.menuOrder(primary, available, ShizukuSettings.isShowUnavailableStartMethods())
        val popup = PopupMenu(context, anchor)
        var order = 0
        // Computer has its own "Using a computer?" link beside the button, so it is not repeated here.
        val methods = others.filter { it != StartMethod.COMPUTER }
        methods.forEachIndexed { i, method ->
            val name = context.getString(R.string.home_start_with, nameOf(context, method))
            val reason = if (method in available) null else unavailableReason(context, method)
            val item = popup.menu.add(0, i, order++, name)
            if (reason != null) {
                val text = context.getString(R.string.start_method_unavailable_format, name, reason)
                val grey = SpannableString(text)
                val color =
                    com.google.android.material.color.MaterialColors
                        .getColor(anchor, com.google.android.material.R.attr.colorOutline)
                grey.setSpan(ForegroundColorSpan(color), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                item.title = grey
            }
        }
        val showWireless = StartMethod.WIRELESS_ADB in available && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val pairId = 100
        val guideId = 101
        if (showWireless) {
            popup.menu.add(1, pairId, order++, R.string.adb_pairing)
            popup.menu.add(1, guideId, order++, R.string.home_wireless_adb_view_guide_button)
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                pairId -> StartWirelessAdbViewHolder.pair(context, binding.icon)
                guideId ->
                    af.shizuku.manager.utils.CustomTabsHelper
                        .launchUrlOrCopy(
                            context,
                            af.shizuku.manager.Helps.ADB_ANDROID11
                                .get(),
                        )
                else -> methods.getOrNull(item.itemId)?.let { runWithConfirm(it, available) }
            }
            true
        }
        popup.setOnDismissListener { binding.splitStartMenu.isChecked = false }
        popup.show()
    }

    override fun onBind() {
        HomeEditMode.applyOverlay(containerBinding)
        IconStyleHelper.applyToCardIcon(binding.icon, originalIcon, "home_start_adaptive")
        val available = availableMethods()
        primary = recommendedMethod(available)
        val method = primary
        val running = data?.isRunning == true
        if (method == null) {
            binding.text1.setText(R.string.home_start_summary_none)
            binding.splitStartRun.setText(R.string.start_method_adb)
        } else {
            val name = nameOf(context, method)
            binding.text1.text = context.getString(R.string.home_start_summary, name)
            binding.splitStartRun.text =
                context.getString(if (running) R.string.home_restart_with else R.string.home_start_with, name)
        }
        binding.splitStartMenu.isChecked = false
        // The computer way has its own link; the menu still lists the other methods and pairing.
        binding.usingComputer.visibility = if (method == null) View.GONE else View.VISIBLE
    }
}
