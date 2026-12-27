package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.scripting.ScriptModule
import af.shizuku.manager.scripting.ScriptModulePackage
import af.shizuku.manager.scripting.ScriptModules
import af.shizuku.manager.utils.sensitivePlainText
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One installed script module: run its action, switch it off, read its files, remove it. */
class ScriptModuleFragment : BaseSettingsFragment() {
    private var module: ScriptModule? = null
    private var running = false

    override fun getTitle(): CharSequence? = module?.info?.name ?: getString(R.string.script_modules_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        load()
    }

    private fun load() {
        val ctx = requireContext().applicationContext
        lifecycleScope.launch {
            module = ScriptModules.find(ctx, arguments?.getString(ARG_ID).orEmpty())
            if (!isAdded) return@launch
            if (module == null) parentFragmentManager.popBackStack() else rebuild()
        }
    }

    private fun rebuild() =
        keepingScrollPosition {
            val screen = preferenceScreen
            screen.removeAll()
            module?.let { fill(it) }
        }

    private fun fill(module: ScriptModule) {
        val ctx = requireContext()
        val info = module.info

        fun row(
            rowKey: String,
            icon: Int,
            rowTitle: String,
            text: String?,
            onClick: (() -> Unit)?,
        ) = preferenceScreen.addPreference(
            Preference(ctx).apply {
                key = rowKey
                title = rowTitle
                summary = text
                setIcon(icon)
                isSelectable = onClick != null
                setOnPreferenceClickListener {
                    onClick?.invoke()
                    true
                }
            },
        )

        row("script_module_about", R.drawable.ic_info_24, ScriptModuleDialogs.byline(ctx, info).ifEmpty { info.id }, info.description.ifEmpty { null }, null)
        preferenceScreen.addPreference(
            GrayableIconSwitchPreference(ctx).apply {
                key = "script_module_enabled"
                title = getString(R.string.script_module_enabled_title)
                summary = getString(R.string.script_module_enabled_summary)
                setIcon(R.drawable.ic_power_settings_new_24)
                isPersistent = false
                isChecked = module.enabled
                setOnPreferenceChangeListener { _, on ->
                    ScriptModules.setEnabled(ctx, info.id, on == true)
                    findPreference<Preference>("script_module_run")?.isEnabled = on == true && info.action != null
                    true
                }
            },
        )
        row(
            "script_module_run",
            R.drawable.ic_outline_play_arrow_24,
            getString(R.string.script_module_run_title),
            getString(if (info.action == null) R.string.script_module_run_none else R.string.script_module_run_summary),
        ) { run(module) }
        findPreference<Preference>("script_module_run")?.isEnabled = module.enabled && info.action != null
        row("script_module_files", R.drawable.ic_code_24, getString(R.string.script_module_files_title), getString(R.string.script_module_files_summary)) { showFiles(module) }
        ScriptModuleDialogs.unsupported(ctx, info)?.let {
            row("script_module_unsupported", R.drawable.ic_warning_24, getString(R.string.script_module_unsupported_title), it, null)
        }
        row("script_module_remove", R.drawable.ic_delete_24, getString(R.string.script_module_remove_title), null) { confirmRemove(module) }
    }

    private fun run(module: ScriptModule) {
        if (running) return
        val ctx = context ?: return
        running = true
        val output = ScriptModuleDialogs.monospace(ctx).apply { text = getString(R.string.script_module_running) }
        val scroll = ScrollView(ctx).apply { addView(output, ViewGroup.LayoutParams(-1, -2)) }
        val dialog =
            MaterialAlertDialogBuilder(ctx)
                .setTitle(module.info.name)
                .setView(scroll)
                .setCancelable(false)
                .setPositiveButton(R.string.stop, null)
                .setNeutralButton(R.string.scripting_copy_output, null)
                .show()
        val main = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        copy.visibility = View.GONE
        var stopped = false
        main.setOnClickListener {
            main.isEnabled = false
            stopped = true
            lifecycleScope.launch { ScriptModules.stopAction(module) }
        }
        lifecycleScope.launch {
            var shown = ""
            val status =
                try {
                    val exit =
                        ScriptModules.runAction(module) { text ->
                            output.post {
                                // Follow the end, unless the user scrolled up to read.
                                val atEnd = !scroll.canScrollVertically(1)
                                shown = text
                                output.text = text
                                if (atEnd) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                            }
                        }
                    when {
                        stopped -> getString(R.string.script_module_stopped)
                        exit == 0 -> getString(R.string.script_module_done)
                        exit == ScriptModules.EXIT_TIMED_OUT -> getString(R.string.script_module_timed_out, ScriptModules.TIMEOUT_SECONDS)
                        else -> getString(R.string.script_module_failed, exit)
                    }
                } catch (e: CancellationException) {
                    dialog.dismiss()
                    throw e
                } catch (e: Exception) {
                    getString(R.string.addon_error_other, e.message ?: e.javaClass.simpleName)
                } finally {
                    running = false
                }
            // Queued behind the last output update.
            output.post {
                output.text = listOf(shown.trimEnd().ifEmpty { getString(R.string.scripting_no_output) }, status).joinToString("\n\n")
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                dialog.setCancelable(true)
                main.isEnabled = true
                main.setText(R.string.action_close)
                main.setOnClickListener { dialog.dismiss() }
                copy.visibility = View.VISIBLE
                copy.setOnClickListener {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(sensitivePlainText(module.info.name, output.text.toString()))
                    Toast.makeText(ctx, R.string.scripting_output_copied, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showFiles(module: ScriptModule) {
        val ctx = context ?: return
        val files = ScriptModulePackage.files(module.dir).toList()
        showDialog(
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.script_module_files_title)
                .setItems(files.map { it.first }.toTypedArray()) { _, i ->
                    lifecycleScope.launch {
                        val text = withContext(Dispatchers.IO) { ScriptModuleDialogs.fileText(ctx, files[i].second) }
                        if (!isAdded) return@launch
                        showDialog(
                            ScriptModuleDialogs
                                .textDialog(ctx, files[i].first, text)
                                .setPositiveButton(R.string.nav_back) { _, _ -> showFiles(module) },
                        )
                    }
                }.setPositiveButton(R.string.action_close, null),
        )
    }

    private fun confirmRemove(module: ScriptModule) {
        val ctx = context ?: return
        showDialog(
            MaterialAlertDialogBuilder(ctx)
                .setTitle(getString(R.string.script_module_remove_confirm, module.info.name))
                .setMessage(R.string.script_module_remove_message)
                .setPositiveButton(R.string.script_module_remove_title) { _, _ ->
                    lifecycleScope.launch {
                        ScriptModules.remove(ctx.applicationContext, module)
                        if (isAdded) parentFragmentManager.popBackStack()
                    }
                }.setNegativeButton(android.R.string.cancel, null),
        )
    }

    companion object {
        const val ARG_ID = "script_module_id"
    }
}
