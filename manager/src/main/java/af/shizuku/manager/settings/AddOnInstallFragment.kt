package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.plugin.PluginManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Adding an add-on, by download or from a file. Both end the same way: it runs, or a dialog says why not. */
abstract class AddOnInstallFragment : BaseSettingsFragment() {
    protected var isInstalling = false
        private set

    /** Called when [isInstalling] or the installed add-ons changed. */
    protected abstract fun onAddOnsChanged()

    protected open fun onAddOnInstalled() = Unit

    private val pickAddOn =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) install { ctx -> PluginManager.installPackage(ctx, uri) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The picked file is only readable while this screen lives, so a half-done install isn't resumed.
        isInstalling = false
    }

    protected fun pickAddOnFile() {
        // Any type: file managers disagree on what a .zip is, and the signature decides anyway.
        runCatching { pickAddOn.launch(arrayOf("*/*")) }
            .onFailure { showInstallError(getString(R.string.addon_error_no_picker)) }
    }

    protected fun downloadAddOn() =
        install { ctx ->
            val catalogue = PluginManager.fetchCatalogue(ctx)
            val addOn = catalogue.plugins.firstOrNull { it.id == PluginManager.PLUGIN_ID_SENTRY }
            if (addOn == null) {
                PluginManager.InstallResult.Failure(catalogue.error ?: ctx.getString(R.string.addon_error_not_published))
            } else {
                PluginManager.installPlugin(ctx, addOn)
            }
        }

    /** Downloads a newer add-on if the release has one. */
    protected fun updateAddOn() {
        val current = context?.let { PluginManager.getInstalledPlugin(it, PluginManager.PLUGIN_ID_SENTRY) } ?: return
        install { ctx ->
            val catalogue = PluginManager.fetchCatalogue(ctx)
            val addOn = catalogue.plugins.firstOrNull { it.id == current.id }
            when {
                addOn == null ->
                    PluginManager.InstallResult.Failure(catalogue.error ?: ctx.getString(R.string.addon_error_not_published))
                addOn.versionCode <= current.versionCode -> null
                else -> PluginManager.installPlugin(ctx, addOn)
            }
        }
    }

    /** [work] returns null when there was nothing to do. */
    private fun install(work: suspend (Context) -> PluginManager.InstallResult?) {
        val ctx = context ?: return
        if (isInstalling) return
        // An update keeps the user's choice; a first install is them asking for it to run.
        val firstInstall = !PluginManager.isSentryPluginInstalled(ctx)
        isInstalling = true
        onAddOnsChanged()
        lifecycleScope.launch {
            val result = work(ctx)
            if (result is PluginManager.InstallResult.Success) {
                if (firstInstall) ShizukuSettings.setCrashReportingEnabled(true)
                PluginManager.reloadSentryPlugin(ctx)
            }
            isInstalling = false
            if (!isAdded) return@launch
            onAddOnsChanged()
            when (result) {
                null -> toast(getString(R.string.addon_up_to_date))
                is PluginManager.InstallResult.Failure -> showInstallError(result.reason)
                is PluginManager.InstallResult.Success -> {
                    val loadError = PluginManager.getLastLoadError(ctx, result.record.id)
                    if (loadError.isNullOrBlank()) {
                        toast(getString(R.string.addon_installed, result.record.name))
                        onAddOnInstalled()
                    } else {
                        showInstallError(getString(R.string.addon_error_not_running, loadError))
                    }
                }
            }
        }
    }

    private fun toast(text: String) {
        Toast.makeText(context ?: return, text, Toast.LENGTH_SHORT).show()
    }

    private fun showInstallError(reason: String) {
        showDialog(
            MaterialAlertDialogBuilder(context ?: return)
                .setIcon(R.drawable.ic_warning_24)
                .setTitle(R.string.addon_error_title)
                .setMessage(reason)
                .setPositiveButton(R.string.addon_from_file_title) { _, _ -> pickAddOnFile() }
                .setNegativeButton(android.R.string.cancel, null),
        )
    }
}
