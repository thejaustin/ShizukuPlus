package af.shizuku.manager.settings

import af.shizuku.common.util.TrustedSigners
import af.shizuku.manager.R
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

class TrustedCertificatesFragment : BaseSettingsFragment() {
    private lateinit var enrolled: PreferenceCategory
    private lateinit var pickApp: Preference
    private lateinit var importCert: Preference
    private var writeInProgress = false
    private var policyRevision = 0L

    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val context = requireContext()
            runRead(R.string.cert_unreadable, {
                require(uri.scheme == "content")
                requireNotNull(context.contentResolver.openInputStream(uri)).use(SigningCertificate::fingerprint)
            }) { confirm(it, getString(R.string.cert_from_file)) }
        }

    override fun getTitle(): CharSequence = getString(R.string.cert_settings_title)

    override fun onCreateSettingsPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_trusted_certificates, rootKey)
        enrolled = requireNotNull(findPreference("cert_enrolled"))
        pickApp = requireNotNull(findPreference("cert_pick_app"))
        importCert = requireNotNull(findPreference("cert_import"))
        pickApp.setOnPreferenceClickListener {
            selectInstalledApp()
            true
        }
        importCert.setOnPreferenceClickListener {
            // Document providers often advertise certificate files as application/octet-stream.
            // The parser enforces the file format independently of that MIME type.
            pickDocument.launch(
                arrayOf("application/pkix-cert", "application/x-x509-ca-cert", "application/x-x509-user-cert", "application/x-pem-file", "application/octet-stream", "text/plain"),
            )
            true
        }
    }

    override fun onResume() {
        super.onResume()
        if (!writeInProgress) refresh()
    }

    private fun service(): IShizukuService = IShizukuService.Stub.asInterface(requireNotNull(Shizuku.getBinder()))

    private fun list(service: IShizukuService): List<String> {
        val raw = requireNotNull(service.getPlusSetting(TrustedSigners.POLICY_LIST))
        if (raw.isEmpty()) return emptyList()
        return raw.split(',').also { digests -> require(digests.all { it.matches(Regex("[0-9a-f]{64}")) }) }
    }

    private suspend fun readPolicy(): List<String>? =
        withContext(Dispatchers.IO) {
            try {
                list(service())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    private fun refresh() {
        val revision = ++policyRevision
        viewLifecycleOwner.lifecycleScope.launch {
            val digests = if (Build.VERSION.SDK_INT >= 28) readPolicy() else null
            if (revision == policyRevision) render(digests)
        }
    }

    private fun render(digests: List<String>?) {
        pickApp.isEnabled = digests != null
        importCert.isEnabled = digests != null
        enrolled.removeAll()
        if (digests.isNullOrEmpty()) {
            val row = Preference(requireContext())
            row.setTitle(
                when {
                    Build.VERSION.SDK_INT < 28 -> R.string.cert_android_required
                    digests == null -> R.string.cert_unavailable
                    else -> R.string.cert_empty
                },
            )
            row.isSelectable = digests == null && Build.VERSION.SDK_INT >= 28
            row.setOnPreferenceClickListener {
                refresh()
                true
            }
            enrolled.addPreference(row)
            return
        }
        for (digest in digests) {
            enrolled.addPreference(
                Preference(requireContext()).apply {
                    title = SigningCertificate.display(digest)
                    isSingleLineTitle = false
                    setSummary(R.string.cert_tap_to_remove)
                    setOnPreferenceClickListener {
                        confirm(digest, null)
                        true
                    }
                },
            )
        }
    }

    private fun selectInstalledApp() {
        val pm = requireContext().packageManager
        runRead(R.string.cert_no_apps, {
            pm.getInstalledApplications(0).map { it.packageName }.sorted().also { require(it.isNotEmpty()) }
        }) { packages ->
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.cert_pick_app)
                .setItems(packages.toTypedArray()) { _, index -> readAppSigners(pm, packages[index]) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun readAppSigners(
        pm: PackageManager,
        packageName: String,
    ) {
        if (Build.VERSION.SDK_INT < 28) return
        runRead(R.string.cert_unreadable, {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val current = requireNotNull(info.signingInfo?.apkContentsSigners)
            require(current.isNotEmpty())
            current.map { signer -> SigningCertificate.fingerprint(signer.toByteArray().inputStream()) }.distinct()
        }) { digests ->
            val source = getString(R.string.cert_from_app, packageName)
            if (digests.size == 1) {
                confirm(digests.single(), source)
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.cert_choose_signer)
                    .setItems(digests.map(SigningCertificate::display).toTypedArray()) { _, i -> confirm(digests[i], source) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    /** Passing a source requests enrollment; the saved list offers removal only. */
    private fun confirm(
        digest: String,
        source: String?,
    ) {
        val fingerprint = SigningCertificate.display(digest)
        val enroll = source != null
        val dialog =
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(if (enroll) R.string.cert_confirm_title else R.string.cert_remove_title)
                .setMessage(
                    if (enroll) getString(R.string.cert_confirm_body, source, fingerprint) else getString(R.string.cert_remove_body, fingerprint),
                ).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(if (enroll) R.string.cert_trust else R.string.cert_remove) { _, _ -> change(digest, enroll) }
                .show()
        dialog.window?.decorView?.filterTouchesWhenObscured = true
    }

    private fun change(
        digest: String,
        enroll: Boolean,
    ) {
        if (writeInProgress) return
        writeInProgress = true
        policyRevision++
        pickApp.isEnabled = false
        importCert.isEnabled = false
        enrolled.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        val server = service()
                        server.setPlusSetting(if (enroll) TrustedSigners.POLICY_ADD else TrustedSigners.POLICY_REMOVE, digest)
                        list(server).also { check((digest in it) == enroll) }
                    }
                render(result)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(requireContext(), R.string.cert_write_failed, Toast.LENGTH_LONG).show()
                render(readPolicy())
            } finally {
                writeInProgress = false
                enrolled.isEnabled = true
            }
        }
    }

    private fun <T> runRead(
        error: Int,
        read: () -> T,
        show: (T) -> Unit,
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                show(withContext(Dispatchers.IO) { read() })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show()
            }
        }
    }
}
