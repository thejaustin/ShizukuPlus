package af.shizuku.manager.plugin

import af.shizuku.manager.BuildConfig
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
 * - Secondary runtime (`js` / `.sjs`): Sandboxed community plugins (manifest/repo support wired now;
 *   JS execution engine attaches cleanly as Phase 5).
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
    private const val KEY_CUSTOM_REPOS = "custom_repo_urls"
    private const val KEY_LAST_LOAD_ERROR = "last_load_error_"

    /** Raise to the current version code when telemetry-api changes in a way older plugins can't follow. */
    private const val OLDEST_USABLE_SENTRY_PLUGIN = 0

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_PLUGIN_BYTES = 25L * 1024L * 1024L // 25 MB safety cap

    sealed class InstallResult {
        data class Success(
            val record: InstalledPluginRecord,
        ) : InstallResult()

        data class Failure(
            val reason: String,
            val cause: Throwable? = null,
        ) : InstallResult()
    }

    /** False in builds without a signing key (local and debug ones), where no plugin can be installed. */
    fun canInstallPlugins(): Boolean = BuildConfig.PLUGIN_PUBLIC_KEY.isNotBlank()

    fun pluginsRootDir(context: Context): File =
        File(context.applicationContext.filesDir, "plugins").apply { mkdirs() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOfficialRepoUrl(): String =
        BuildConfig.PLUGIN_REPO_URL.ifBlank {
            "https://github.com/thejaustin/ShizukuPlus/releases/latest/download/plugins.json"
        }

    fun getCustomRepoUrls(context: Context): List<String> =
        prefs(context)
            .getStringSet(KEY_CUSTOM_REPOS, emptySet())
            ?.sorted()
            ?: emptyList()

    fun addCustomRepoUrl(
        context: Context,
        url: String,
    ): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://")) return false
        val updated = getCustomRepoUrls(context).toMutableSet()
        updated.add(trimmed)
        prefs(context).edit().putStringSet(KEY_CUSTOM_REPOS, updated).apply()
        return true
    }

    fun removeCustomRepoUrl(
        context: Context,
        url: String,
    ) {
        val updated = getCustomRepoUrls(context).toMutableSet()
        updated.remove(url)
        prefs(context).edit().putStringSet(KEY_CUSTOM_REPOS, updated).apply()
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

    /**
     * Fetches plugin manifests from the official repository URL plus any user-added custom repos.
     */
    suspend fun fetchAvailablePlugins(context: Context): List<PluginDescriptor> =
        withContext(Dispatchers.IO) {
            val urls = listOf(getOfficialRepoUrl()) + getCustomRepoUrls(context)
            val discovered = linkedMapOf<String, PluginDescriptor>()
            for (repoUrl in urls) {
                runCatching {
                    val json = httpGetText(repoUrl)
                    PluginManifestParser.parseRepositoryManifest(json, repoUrl).forEach { desc ->
                        // Official repo takes precedence on duplicate IDs
                        discovered.putIfAbsent(desc.id, desc)
                    }
                }.onFailure { e ->
                    Timber.w(e, "Failed to fetch plugin manifest from %s", repoUrl)
                }
            }
            discovered.values.toList()
        }

    /**
     * Downloads, verifies (SHA-256 + Ed25519 signature), and installs a plugin bundle into
     * read-only app-private storage (`filesDir/plugins/<id>/`).
     */
    suspend fun installPlugin(
        context: Context,
        descriptor: PluginDescriptor,
    ): InstallResult =
        withContext(Dispatchers.IO) {
            if (!descriptor.artifactUrl.startsWith("https://")) {
                return@withContext InstallResult.Failure("Only HTTPS plugin URLs are allowed")
            }
            if (descriptor.minAppVersionCode > BuildConfig.VERSION_CODE) {
                return@withContext InstallResult.Failure(
                    "Requires Shizuku+ build r${descriptor.minAppVersionCode} or newer",
                )
            }

            val pinnedEntry = PINNED_ENTRY_CLASSES[descriptor.id]
            if (descriptor.runtime == PluginRuntime.DEX) {
                if (pinnedEntry == null) {
                    return@withContext InstallResult.Failure("Unknown plugin id; refusing to install code plugin")
                }
                if (descriptor.entryClass.isNotBlank() && descriptor.entryClass != pinnedEntry) {
                    return@withContext InstallResult.Failure("Plugin entry class does not match the pinned class")
                }
            }
            val installed = getInstalledPlugin(context, descriptor.id)
            if (installed != null && descriptor.versionCode < installed.versionCode) {
                return@withContext InstallResult.Failure(
                    "Refusing to downgrade from r${installed.versionCode} to r${descriptor.versionCode}",
                )
            }
            if (descriptor.sha256.isBlank() || descriptor.signature.isBlank()) {
                return@withContext InstallResult.Failure("Plugin manifest is missing its checksum or signature")
            }

            val stagingDir = File(context.cacheDir, "plugin_staging").apply { mkdirs() }
            val ext = if (descriptor.runtime == PluginRuntime.DEX) "spp" else "sjs"
            val tempFile = File(stagingDir, "${descriptor.id}-${descriptor.versionCode}.$ext.tmp")

            try {
                downloadToFile(descriptor.artifactUrl, tempFile)

                // 1. Verify SHA-256 checksum (mandatory: empty/missing is a failure)
                if (!PluginSignatureVerifier.verifySha256(tempFile, descriptor.sha256)) {
                    tempFile.delete()
                    return@withContext InstallResult.Failure("SHA-256 checksum mismatch")
                }

                // 2. Verify the Ed25519 signature over descriptor + artifact hash, for every
                //    runtime (DEX and JS). Fails closed when no key is pinned.
                val entryClass = if (descriptor.runtime == PluginRuntime.DEX) pinnedEntry.orEmpty() else descriptor.entryClass
                if (!verifyDescriptorSignature(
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
                ) {
                    tempFile.delete()
                    return@withContext InstallResult.Failure("Invalid plugin signature (or no signing key pinned)")
                }

                val targetDir = File(pluginsRootDir(context), sanitizeId(descriptor.id)).apply { mkdirs() }
                val finalFile = File(targetDir, "${descriptor.versionCode}.$ext")
                // Copy beside the old file first: a full disk must not cost a working plugin.
                val incoming = File(targetDir, "incoming.tmp")
                try {
                    tempFile.copyTo(incoming, overwrite = true)
                    finalFile.setWritable(true)
                    if (!incoming.renameTo(finalFile)) throw java.io.IOException("Couldn't store the plugin")
                } finally {
                    incoming.delete()
                    tempFile.delete()
                }
                targetDir.listFiles()?.filter { it != finalFile }?.forEach { old ->
                    old.setWritable(true)
                    old.delete()
                }

                // CRITICAL for Android 14+ DCL: lock permissions read-only before any classloader touches it
                finalFile.setReadOnly()

                val computedSha = PluginSignatureVerifier.sha256Hex(finalFile)
                val record =
                    InstalledPluginRecord(
                        id = descriptor.id,
                        name = descriptor.name,
                        version = descriptor.version,
                        versionCode = descriptor.versionCode,
                        runtime = descriptor.runtime,
                        trustTier = descriptor.trustTier,
                        entryClass = entryClass,
                        sha256 = computedSha,
                        signature = descriptor.signature,
                        minAppVersionCode = descriptor.minAppVersionCode,
                        permissions = descriptor.permissions,
                        filePath = finalFile.absolutePath,
                        installedAt = System.currentTimeMillis(),
                    )
                saveInstalledRecord(context, record)
                prefs(context).edit().remove(KEY_LAST_LOAD_ERROR + descriptor.id).apply()

                InstallResult.Success(record)
            } catch (e: Exception) {
                tempFile.delete()
                Timber.e(e, "Failed to install plugin %s", descriptor.id)
                InstallResult.Failure(e.message ?: "Download failed", e)
            }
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
                    "Plugin failed to initialize (check DSN or quota)",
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
        prefs(context).edit().putString(KEY_INSTALLED_JSON, arr.toString()).apply()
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
            if (code !in 200..299) throw IllegalStateException("HTTP $code from $url")
            conn.inputStream.bufferedReader().use { it.readText() }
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
            if (code !in 200..299) throw IllegalStateException("HTTP $code downloading plugin")
            var total = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_PLUGIN_BYTES) {
                            throw IllegalStateException("Plugin exceeds maximum allowed size")
                        }
                        output.write(buf, 0, read)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
}
