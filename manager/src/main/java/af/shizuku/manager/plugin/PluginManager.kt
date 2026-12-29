package af.shizuku.manager.plugin

import af.shizuku.manager.BuildConfig
import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.CrashHandler
import af.shizuku.manager.utils.EnvironmentUtils
import af.shizuku.manager.utils.SentryEventDeduper
import af.shizuku.manager.utils.TelemetryScrubber
import af.shizuku.telemetry.Telemetry
import af.shizuku.telemetry.TelemetryConfig
import af.shizuku.telemetry.TelemetryHostCallbacks
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Central lifecycle manager for ShizukuPlus downloadable plugins:
 * - Primary runtime (`dex` / `.spp`): Official signed bundles (starting with Sentry Crash Reporting).
 * - Secondary runtime (`js` / `.sjs`): described by the manifest format only. Nothing can run it yet, so
 *   the app offers no way to add one (#363 needs a threat model first).
 *
 * All plugins live in app-private `filesDir/plugins/` so they never bloat the user's installed app
 * list or app drawer.
 */
object PluginManager {
    const val PLUGIN_ID_SENTRY = "af.shizuku.plugin.sentry"
    const val SENTRY_ENTRY_CLASS = "af.shizuku.plugin.sentry.SentryTelemetryPlugin"

    /** Plugin ids that may load code, and the only entry class each is allowed to load. */
    private val PINNED_ENTRY_CLASSES = mapOf(PLUGIN_ID_SENTRY to SENTRY_ENTRY_CLASS)

    private const val PREFS_NAME = "shizuku_plugins"
    private const val KEY_INSTALLED_JSON = "installed_plugins_json"
    private const val KEY_LAST_LOAD_ERROR = "last_load_error_"

    /** Raise to the current version code when telemetry-api changes in a way older plugins can't follow. */
    private const val OLDEST_USABLE_SENTRY_PLUGIN = 0

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_PLUGIN_BYTES = 25L * 1024L * 1024L // 25 MB safety cap
    private const val MAX_CATALOGUE_BYTES = 256 * 1024L

    sealed class InstallResult {
        data class Success(
            val record: InstalledPluginRecord,
        ) : InstallResult()

        data class Failure(
            val reason: String,
            val cause: Throwable? = null,
        ) : InstallResult()
    }

    /** False in builds without a signing key, where no plugin can be installed. */
    fun canInstallPlugins(): Boolean = BuildConfig.PLUGIN_PUBLIC_KEY.isNotBlank()

    fun pluginsRootDir(context: Context): File =
        File(context.applicationContext.filesDir, "plugins").apply { mkdirs() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOfficialRepoUrl(): String =
        BuildConfig.PLUGIN_REPO_URL.ifBlank {
            "https://github.com/thejaustin/ShizukuPlus/releases/latest/download/plugins.json"
        }

    fun getInstalledPlugins(context: Context): List<InstalledPluginRecord> {
        val raw = prefs(context).getString(KEY_INSTALLED_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val filePath = obj.optString("filePath")
                    if (filePath.isBlank() || !File(filePath).isFile) continue
                    val runtime = PluginRuntime.fromWire(obj.optString("runtime", "dex")) ?: continue
                    add(
                        InstalledPluginRecord(
                            id = obj.getString("id"),
                            name = obj.optString("name", obj.getString("id")),
                            version = obj.optString("version", "1.0.0"),
                            versionCode = obj.optInt("versionCode", 1),
                            runtime = runtime,
                            trustTier = PluginTrustTier.fromWire(obj.optString("trustTier", "official")),
                            entryClass = obj.optString("entryClass", ""),
                            sha256 = obj.optString("sha256", ""),
                            signature = obj.optString("signature", ""),
                            minAppVersionCode = obj.optInt("minAppVersionCode", 0),
                            permissions = PluginManifestParser.parseStringList(obj.optJSONArray("permissions")),
                            filePath = filePath,
                            installedAt = obj.optLong("installedAt", 0L),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to parse installed plugins registry")
            emptyList()
        }
    }

    fun getInstalledPlugin(
        context: Context,
        pluginId: String,
    ): InstalledPluginRecord? = getInstalledPlugins(context).firstOrNull { it.id == pluginId }

    fun isSentryPluginInstalled(context: Context): Boolean =
        getInstalledPlugin(context, PLUGIN_ID_SENTRY) != null

    fun getSentryInstallState(context: Context): PluginInstallState {
        val installed = isSentryPluginInstalled(context)
        if (!installed) return PluginInstallState.NOT_INSTALLED
        if (!ShizukuSettings.isCrashReportingEnabled()) return PluginInstallState.INSTALLED_DISABLED
        if (ShizukuSettings.isSentryLimitReached()) return PluginInstallState.QUOTA_REACHED
        if (Telemetry.activePluginId() == PLUGIN_ID_SENTRY && Telemetry.isActive()) {
            return PluginInstallState.ACTIVE
        }
        val lastErr = prefs(context).getString(KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY, null)
        return if (!lastErr.isNullOrBlank()) {
            PluginInstallState.LOAD_FAILED
        } else {
            PluginInstallState.INSTALLED_DISABLED
        }
    }

    fun getLastLoadError(
        context: Context,
        pluginId: String,
    ): String? = prefs(context).getString(KEY_LAST_LOAD_ERROR + pluginId, null)

    /** What the release offers, or why it couldn't be read. */
    data class Catalogue(
        val plugins: List<PluginDescriptor>,
        val error: String? = null,
    )

    suspend fun fetchCatalogue(context: Context): Catalogue =
        withContext(Dispatchers.IO) {
            val url = getOfficialRepoUrl()
            try {
                val found = PluginManifestParser.parseRepositoryManifest(httpGetText(url), url)
                if (found.isEmpty()) {
                    Catalogue(found, context.getString(R.string.addon_error_not_published))
                } else {
                    Catalogue(found)
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to fetch plugin manifest from %s", url)
                Catalogue(emptyList(), describe(context, e))
            }
        }

    private class HttpException(
        val code: Int,
    ) : java.io.IOException("HTTP $code")

    private fun describe(
        context: Context,
        e: Throwable,
    ): String =
        when {
            e is HttpException && e.code == 404 -> context.getString(R.string.addon_error_not_published)
            e is HttpException -> context.getString(R.string.addon_error_server, e.code)
            e is java.net.UnknownHostException ||
                e is java.net.SocketException ||
                e is java.net.SocketTimeoutException ||
                e is javax.net.ssl.SSLException -> context.getString(R.string.addon_error_offline)
            else -> context.getString(R.string.addon_error_other, e.message ?: e.javaClass.simpleName)
        }

    /** One install at a time: they share staging files, and leaving the screen doesn't stop a running copy. */
    private val installLock = Mutex()

    private fun stagingFile(
        context: Context,
        name: String,
    ) = File(File(context.cacheDir, "plugin_staging").apply { mkdirs() }, name)

    /** Downloads what [descriptor] points to, then installs it. */
    suspend fun installPlugin(
        context: Context,
        descriptor: PluginDescriptor,
    ): InstallResult =
        withContext(Dispatchers.IO) {
            installLock.withLock {
                refusal(context, descriptor)?.let { return@withLock InstallResult.Failure(it) }
                if (!descriptor.artifactUrl.startsWith("https://")) {
                    return@withLock InstallResult.Failure(context.getString(R.string.addon_error_signature))
                }
                val bundle = stagingFile(context, "download.tmp")
                try {
                    downloadToFile(descriptor.artifactUrl, bundle)
                    installBundle(context, descriptor, bundle)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to install plugin %s", descriptor.id)
                    InstallResult.Failure(describe(context, e), e)
                } finally {
                    bundle.delete()
                }
            }
        }

    /** Installs a one-file add-on (see [AddOnPackage]) the user picked. Same checks as a download. */
    suspend fun installPackage(
        context: Context,
        uri: android.net.Uri,
    ): InstallResult =
        withContext(Dispatchers.IO) {
            installLock.withLock {
                val picked = stagingFile(context, "picked.tmp")
                val bundle = stagingFile(context, "picked-bundle.tmp")
                try {
                    val input =
                        context.contentResolver.openInputStream(uri)
                            ?: return@withLock InstallResult.Failure(context.getString(R.string.addon_error_not_addon))
                    input.use { from -> picked.outputStream().use { AddOnPackage.copyCapped(from, it, MAX_PLUGIN_BYTES) } }
                    val descriptor =
                        AddOnPackage.read(picked, bundle, MAX_PLUGIN_BYTES)
                            ?: return@withLock InstallResult.Failure(context.getString(R.string.addon_error_not_addon))
                    refusal(context, descriptor)?.let { return@withLock InstallResult.Failure(it) }
                    installBundle(context, descriptor, bundle)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to install an add-on file")
                    InstallResult.Failure(context.getString(R.string.addon_error_other, e.message ?: e.javaClass.simpleName), e)
                } finally {
                    picked.delete()
                    bundle.delete()
                }
            }
        }

    /** Why [descriptor] can't be installed here, before spending a download on it. */
    private fun refusal(
        context: Context,
        descriptor: PluginDescriptor,
    ): String? {
        if (!canInstallPlugins()) return context.getString(R.string.addon_error_no_key)
        val pinnedEntry = PINNED_ENTRY_CLASSES[descriptor.id]
        if (descriptor.runtime != PluginRuntime.DEX || pinnedEntry == null) {
            return context.getString(R.string.addon_error_unknown)
        }
        if (descriptor.entryClass.isNotBlank() && descriptor.entryClass != pinnedEntry) {
            return context.getString(R.string.addon_error_unknown)
        }
        if (descriptor.sha256.isBlank() || descriptor.signature.isBlank()) {
            return context.getString(R.string.addon_error_signature)
        }
        if (descriptor.minAppVersionCode > BuildConfig.VERSION_CODE) {
            return context.getString(R.string.addon_error_needs_newer_app, descriptor.minAppVersionCode)
        }
        val installed = getInstalledPlugin(context, descriptor.id)
        if (installed != null && descriptor.versionCode < installed.versionCode) {
            return context.getString(R.string.addon_error_older, installed.version)
        }
        return null
    }

    /**
     * Verifies [bundle] (SHA-256 + Ed25519 signature) and moves it into read-only app-private storage
     * (`filesDir/plugins/<id>/`). Call only after [refusal] returned null.
     */
    private fun installBundle(
        context: Context,
        descriptor: PluginDescriptor,
        bundle: File,
    ): InstallResult {
        val entryClass = PINNED_ENTRY_CLASSES.getValue(descriptor.id)
        // Fails closed: a missing checksum, signature or pinned key is a failure too.
        val genuine =
            PluginSignatureVerifier.verifySha256(bundle, descriptor.sha256) &&
                verifyDescriptorSignature(
                    descriptor.id,
                    descriptor.version,
                    descriptor.versionCode,
                    descriptor.runtime,
                    entryClass,
                    descriptor.minAppVersionCode,
                    descriptor.sha256,
                    descriptor.permissions,
                    descriptor.signature,
                )
        if (!genuine) return InstallResult.Failure(context.getString(R.string.addon_error_signature))

        val targetDir = File(pluginsRootDir(context), sanitizeId(descriptor.id)).apply { mkdirs() }
        val finalFile = File(targetDir, "${descriptor.versionCode}.spp")
        // Copy beside the old file first: a full disk must not cost a working plugin.
        val incoming = File(targetDir, "incoming.tmp")
        try {
            bundle.copyTo(incoming, overwrite = true)
            if (!PluginSignatureVerifier.verifySha256(incoming, descriptor.sha256)) throw java.io.IOException("The copy doesn't match")
            finalFile.setWritable(true)
            if (!incoming.renameTo(finalFile)) throw java.io.IOException("Couldn't store the plugin")
        } finally {
            incoming.delete()
        }
        // CRITICAL for Android 14+ DCL: lock permissions read-only before any classloader touches it
        finalFile.setReadOnly()

        val record =
            InstalledPluginRecord(
                id = descriptor.id,
                name = descriptor.name,
                version = descriptor.version,
                versionCode = descriptor.versionCode,
                runtime = descriptor.runtime,
                // Only add-ons signed with our key get this far, whatever the manifest claims.
                trustTier = PluginTrustTier.OFFICIAL,
                entryClass = entryClass,
                sha256 = PluginSignatureVerifier.sha256Hex(finalFile),
                signature = descriptor.signature,
                minAppVersionCode = descriptor.minAppVersionCode,
                permissions = descriptor.permissions,
                filePath = finalFile.absolutePath,
                installedAt = System.currentTimeMillis(),
            )
        saveInstalledRecord(context, record)
        // Only now: until the record is stored it still points to the old file.
        targetDir.listFiles()?.filter { it != finalFile }?.forEach { old ->
            old.setWritable(true)
            old.delete()
        }
        prefs(context).edit().remove(KEY_LAST_LOAD_ERROR + descriptor.id).apply()
        return InstallResult.Success(record)
    }

    private fun verifyDescriptorSignature(
        id: String,
        version: String,
        versionCode: Int,
        runtime: PluginRuntime,
        entryClass: String,
        minAppVersionCode: Int,
        sha256: String,
        permissions: List<String>,
        signature: String,
    ): Boolean {
        val pinnedKey = BuildConfig.PLUGIN_PUBLIC_KEY.trim()
        if (pinnedKey.isEmpty() || signature.isBlank() || sha256.isBlank()) return false
        val message =
            PluginSignatureVerifier.signedMessage(
                id,
                version,
                versionCode,
                runtime,
                entryClass,
                minAppVersionCode,
                sha256,
                permissions,
            )
        return PluginSignatureVerifier.verifyEd25519(message, signature, pinnedKey)
    }

    fun uninstallPlugin(
        context: Context,
        pluginId: String,
    ) {
        if (pluginId == PLUGIN_ID_SENTRY) {
            Telemetry.detach()
            ShizukuSettings.setCrashReportingEnabled(false)
        }
        val remaining = getInstalledPlugins(context).filterNot { it.id == pluginId }
        persistInstalledList(context, remaining)
        val dir = File(pluginsRootDir(context), sanitizeId(pluginId))
        dir.listFiles()?.forEach { f ->
            f.setWritable(true)
            f.delete()
        }
        dir.delete()
        prefs(context).edit().remove(KEY_LAST_LOAD_ERROR + pluginId).apply()
    }

    /**
     * Loads and initializes the installed Sentry `.spp` plugin if present and enabled.
     * Safe to call repeatedly when toggles change (cleanly re-initializes with new config).
     */
    fun startSentryPlugin(context: Context): Boolean {
        val ctx = context.applicationContext
        if (!ShizukuSettings.isCrashReportingEnabled()) {
            Telemetry.detach()
            return false
        }
        val record = getInstalledPlugin(ctx, PLUGIN_ID_SENTRY)
        if (record == null) {
            Telemetry.detach()
            return false
        }

        if (record.minAppVersionCode > BuildConfig.VERSION_CODE || record.versionCode < OLDEST_USABLE_SENTRY_PLUGIN) {
            prefs(ctx).edit().putString(KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY, "Made for another version of Shizuku+; please reinstall").apply()
            Telemetry.detach()
            return false
        }

        val sppFile = File(record.filePath)
        val pinnedEntry = PINNED_ENTRY_CLASSES[PLUGIN_ID_SENTRY]!!
        // Re-verify on every load: stored SHA-256 against the file, then the signature over the
        // descriptor fields + that hash, and the pinned entry class. Fails closed.
        val actualSha = if (sppFile.isFile) PluginSignatureVerifier.sha256Hex(sppFile) else ""
        val intact =
            record.runtime == PluginRuntime.DEX &&
                record.sha256.isNotBlank() &&
                actualSha.equals(record.sha256, ignoreCase = true) &&
                (record.entryClass.isBlank() || record.entryClass == pinnedEntry) &&
                verifyDescriptorSignature(
                    record.id,
                    record.version,
                    record.versionCode,
                    record.runtime,
                    pinnedEntry,
                    record.minAppVersionCode,
                    record.sha256,
                    record.permissions,
                    record.signature,
                )
        if (!intact) {
            val err = "Plugin integrity check failed; please reinstall"
            Timber.e("Sentry plugin integrity/signature check failed on load; refusing to load")
            prefs(ctx).edit().putString(KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY, err).apply()
            Telemetry.detach()
            return false
        }

        val plugin =
            DexPluginLoader.loadTelemetryPlugin(
                context = ctx,
                sppFile = sppFile,
                entryClass = pinnedEntry,
            )
        if (plugin == null) {
            prefs(ctx)
                .edit()
                .putString(
                    KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY,
                    "Failed to load plugin bundle (incompatible or corrupted)",
                ).apply()
            Telemetry.detach()
            return false
        }

        val config = buildTelemetryConfig()
        val callbacks = buildHostCallbacks(ctx)
        val ok = runCatching { plugin.initialize(ctx, config, callbacks) }.getOrDefault(false)
        if (ok) {
            Telemetry.attach(plugin)
            prefs(ctx).edit().remove(KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY).apply()
        } else {
            prefs(ctx)
                .edit()
                .putString(
                    KEY_LAST_LOAD_ERROR + PLUGIN_ID_SENTRY,
                    ctx.getString(R.string.sentry_plugin_error_no_address),
                ).apply()
            Telemetry.detach()
        }
        return ok
    }

    fun reloadSentryPlugin(context: Context): Boolean {
        Telemetry.detach()
        return startSentryPlugin(context)
    }

    private fun buildTelemetryConfig(): TelemetryConfig =
        TelemetryConfig(
            customDsn = ShizukuSettings.getSentryCustomDsn(),
            release = "shizuku-plus@${BuildConfig.VERSION_NAME}",
            dist = "${BuildConfig.VERSION_CODE}",
            environment = if (BuildConfig.DEBUG) "development" else "production",
            appVariant = BuildConfig.VERSION_NAME,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            isDebug = BuildConfig.DEBUG,
            captureNonFatalErrors = ShizukuSettings.isSentryNonFatalEnabled(),
            enableSessionTracking = ShizukuSettings.isSentrySessionTrackingEnabled(),
            enableBreadcrumbs = ShizukuSettings.isSentryBreadcrumbsEnabled(),
            enableUserInteractionBreadcrumbs = ShizukuSettings.isSentryBreadcrumbsEnabled(),
            enableAnrDetection = ShizukuSettings.isSentryAnrEnabled(),
            includeDeviceDiagnosticTags = ShizukuSettings.isSentryDeviceTagsEnabled(),
            wifiOnlyUploads = ShizukuSettings.isSentryWifiOnlyEnabled(),
            mappingUuid = BuildConfig.MAPPING_UUID,
        )

    private fun buildHostCallbacks(context: Context): TelemetryHostCallbacks =
        object : TelemetryHostCallbacks {
            override fun scrub(text: String?): String? = TelemetryScrubber.scrub(text)

            override fun shouldSendDeduped(
                tag: String,
                message: String,
            ): Boolean = SentryEventDeduper.shouldSend(tag, message)

            override fun checkDailyLimitAndIncrement(): Boolean =
                SentryEventDeduper.checkDailyLimitAndIncrement()

            override fun isQuotaReached(): Boolean = ShizukuSettings.isSentryLimitReached()

            override fun collectDiagnosticTags(): Map<String, String> =
                buildMap {
                    put("shizuku_state", if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) "connected" else "disconnected")
                    put("is_rooted", runCatching { Shell.isAppGrantedRoot().toString() }.getOrDefault("false"))
                    put("manufacturer", Build.MANUFACTURER)
                    if (EnvironmentUtils.isSamsung()) {
                        put("oneui_version", EnvironmentUtils.getOneUiVersion().toString())
                    }
                    if (EnvironmentUtils.isOppo() || EnvironmentUtils.isOnePlus()) {
                        put("coloros_version", EnvironmentUtils.getColorOsVersion())
                    }
                    if (EnvironmentUtils.isXiaomi()) {
                        put("hyperos_version", EnvironmentUtils.getHyperOsVersion())
                    }
                    if (EnvironmentUtils.isTCL()) {
                        put("vendor", "tcl")
                    }
                }

            override fun onCrashEventCaptured(eventId: String) {
                CrashHandler.noteSentryEvent(context, eventId)
            }

            override fun isUnmeteredNetwork(): Boolean {
                val cm =
                    context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                        ?: return false
                val active = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(active) ?: return false
                return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
        }

    private fun saveInstalledRecord(
        context: Context,
        record: InstalledPluginRecord,
    ) {
        val current = getInstalledPlugins(context).filterNot { it.id == record.id } + record
        persistInstalledList(context, current)
    }

    private fun persistInstalledList(
        context: Context,
        list: List<InstalledPluginRecord>,
    ) {
        val arr = JSONArray()
        list.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("name", rec.name)
                    put("version", rec.version)
                    put("versionCode", rec.versionCode)
                    put("runtime", rec.runtime.wireValue)
                    put("trustTier", rec.trustTier.wireValue)
                    put("entryClass", rec.entryClass)
                    put("sha256", rec.sha256)
                    put("signature", rec.signature)
                    put("minAppVersionCode", rec.minAppVersionCode)
                    put("permissions", JSONArray(rec.permissions))
                    put("filePath", rec.filePath)
                    put("installedAt", rec.installedAt)
                },
            )
        }
        prefs(context).edit().putString(KEY_INSTALLED_JSON, arr.toString()).commit()
    }

    private fun httpGetText(url: String): String {
        val conn =
            (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ShizukuPlus/${BuildConfig.VERSION_NAME}")
            }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpException(code)
            val text = java.io.ByteArrayOutputStream()
            conn.inputStream.use { AddOnPackage.copyCapped(it, text, MAX_CATALOGUE_BYTES) }
            text.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadToFile(
        url: String,
        dest: File,
    ) {
        val conn =
            (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ShizukuPlus/${BuildConfig.VERSION_NAME}")
            }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpException(code)
            conn.inputStream.use { input ->
                dest.outputStream().use { AddOnPackage.copyCapped(input, it, MAX_PLUGIN_BYTES) }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
}
