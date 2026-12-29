package af.shizuku.plugin.sentry

import af.shizuku.telemetry.TelemetryConfig
import af.shizuku.telemetry.TelemetryHostCallbacks
import af.shizuku.telemetry.TelemetryLevel
import af.shizuku.telemetry.TelemetryPlugin
import af.shizuku.telemetry.TelemetrySpan
import android.content.Context
import io.sentry.Breadcrumb
import io.sentry.ISpan
import io.sentry.ScopesAdapter
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SpanStatus
import io.sentry.android.core.SentryAndroid
import io.sentry.android.timber.SentryTimberTree
import io.sentry.protocol.Message
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dynamically loaded Sentry implementation of [TelemetryPlugin].
 *
 * Packaged as a standalone signed `.spp` DEX bundle so the base Shizuku+ APK contains zero
 * `io.sentry.*` classes. Loaded via `DexClassLoader` only when the user opts in.
 */
class SentryTelemetryPlugin : TelemetryPlugin {
    override val id: String = "af.shizuku.plugin.sentry"
    override val displayName: String = "Sentry Crash Reporting"

    private val sessionEventCount = AtomicInteger(0)

    @Volatile
    private var plantedTree: Timber.Tree? = null

    @Volatile
    private var lastScrubbedPayload: String? = null

    @Volatile
    private var activeConfig: TelemetryConfig? = null

    @Volatile
    private var hostCallbacks: TelemetryHostCallbacks? = null

    override fun initialize(
        context: Context,
        config: TelemetryConfig,
        callbacks: TelemetryHostCallbacks,
    ): Boolean {
        val dsn = config.customDsn.trim().ifEmpty { BuildConfig.DEFAULT_SENTRY_DSN.trim() }
        if (dsn.isEmpty()) {
            Timber.w("Sentry plugin: DSN is empty, skipping initialization")
            return false
        }
        if (callbacks.isQuotaReached()) {
            Timber.i("Sentry plugin: quota reached, skipping initialization")
            return false
        }

        // Re-initialize cleanly if already active with older settings.
        if (Sentry.isEnabled()) {
            shutdown()
        }

        activeConfig = config
        hostCallbacks = callbacks
        sessionEventCount.set(0)

        return try {
            SentryAndroid.init(context.applicationContext) { options ->
                options.dsn = dsn

                // Never attach screenshots or view hierarchies (privacy + free-tier quota).
                options.isAttachScreenshot = false
                options.isAttachViewHierarchy = false

                // No APM / performance transactions.
                options.isEnableUserInteractionTracing = false
                options.isEnableAutoActivityLifecycleTracing = false
                options.tracesSampleRate = 0.0
                options.profilesSampleRate = 0.0

                // User-configurable privacy toggles
                options.isEnableUserInteractionBreadcrumbs =
                    config.enableBreadcrumbs && config.enableUserInteractionBreadcrumbs
                options.maxBreadcrumbs = if (config.enableBreadcrumbs) 100 else 0
                options.isAnrEnabled = config.enableAnrDetection
                options.anrTimeoutIntervalMillis = 10_000L
                options.isEnableAutoSessionTracking = config.enableSessionTracking
                options.sessionTrackingIntervalMillis = 30_000L
                // The bundle holds no native library, so there is nothing to catch native crashes with.
                options.isEnableNdk = false
                options.isSendDefaultPii = false

                // Release & environment metadata
                options.release = config.release
                options.environment = config.environment
                options.dist = config.dist
                config.mappingUuid.takeIf { it.isNotEmpty() }?.let { options.proguardUuid = it }

                options.setBeforeBreadcrumb { breadcrumb, _ ->
                    if (!config.enableBreadcrumbs) return@setBeforeBreadcrumb null
                    breadcrumb.message = callbacks.scrub(breadcrumb.message)
                    breadcrumb
                }

                options.setBeforeSend { event, _ ->
                    processBeforeSend(event, config, callbacks)
                }
            }

            Sentry.setUser(null)
            Sentry.setTag("app_variant", config.appVariant)

            // Plant SentryTimberTree only when breadcrumbs or non-fatal error capture is enabled.
            if (config.enableBreadcrumbs || config.captureNonFatalErrors) {
                val minEventLevel =
                    if (config.captureNonFatalErrors) SentryLevel.ERROR else SentryLevel.FATAL
                val minBreadcrumbLevel =
                    if (config.enableBreadcrumbs) SentryLevel.INFO else SentryLevel.FATAL
                val tree =
                    SentryTimberTree(
                        ScopesAdapter.getInstance(),
                        minEventLevel,
                        minBreadcrumbLevel,
                    )
                Timber.plant(tree)
                plantedTree = tree
            }

            Timber.d("Sentry plugin initialized (nonFatal=%s, sessions=%s, breadcrumbs=%s, anr=%s)",
                config.captureNonFatalErrors,
                config.enableSessionTracking,
                config.enableBreadcrumbs,
                config.enableAnrDetection,
            )
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to initialize Sentry plugin")
            false
        }
    }

    override fun shutdown() {
        plantedTree?.let { tree ->
            runCatching { Timber.uproot(tree) }
            plantedTree = null
        }
        runCatching { Sentry.close() }
        activeConfig = null
        hostCallbacks = null
    }

    override fun isEnabled(): Boolean = runCatching { Sentry.isEnabled() }.getOrDefault(false)

    override fun addBreadcrumb(
        message: String,
        category: String?,
        level: TelemetryLevel,
    ) {
        val cfg = activeConfig ?: return
        if (!cfg.enableBreadcrumbs || !isEnabled()) return
        val scrubbed = hostCallbacks?.scrub(message) ?: message
        Sentry.addBreadcrumb(
            Breadcrumb(scrubbed).apply {
                if (category != null) this.category = category
                this.level = level.toSentryLevel()
            },
        )
    }

    override fun captureException(throwable: Throwable) {
        val cfg = activeConfig ?: return
        if (!cfg.captureNonFatalErrors || !isEnabled()) return
        Sentry.captureException(throwable)
    }

    override fun captureServerEvent(
        tag: String,
        message: String,
        level: TelemetryLevel,
        stacktrace: String?,
    ) {
        val cfg = activeConfig ?: return
        if (!cfg.captureNonFatalErrors || !isEnabled()) return
        Sentry.withScope { scope ->
            scope.setTag("server_side", "true")
            scope.setTag("server_tag", tag)
            val event = SentryEvent()
            event.level = level.toSentryLevel()
            val sentryMessage = Message()
            sentryMessage.formatted = "[$tag] $message"
            event.message = sentryMessage
            event.fingerprints = listOf("server", tag, message.replace(Regex("\\d+"), "#"))
            if (!stacktrace.isNullOrBlank()) {
                event.setExtra("server_stacktrace", stacktrace)
            }
            Sentry.captureEvent(event)
        }
    }

    override fun startSpan(
        operation: String,
        description: String,
    ): TelemetrySpan? {
        if (!isEnabled()) return null
        val child = Sentry.getSpan()?.startChild(operation, description) ?: return null
        return SentrySpanAdapter(child)
    }

    override fun sendTestEvent(): String? {
        if (!isEnabled()) return null
        val event = SentryEvent().apply {
            level = SentryLevel.INFO
            message = Message().apply {
                formatted = "Shizuku+ Sentry plugin diagnostic test event"
            }
            setTag("diagnostic_test", "true")
        }
        val id = Sentry.captureEvent(event)
        return id.toString().takeIf { it.isNotBlank() && it != "00000000000000000000000000000000" }
    }

    override fun getLastScrubbedPayload(): String? = lastScrubbedPayload

    private fun processBeforeSend(
        event: SentryEvent,
        config: TelemetryConfig,
        callbacks: TelemetryHostCallbacks,
    ): SentryEvent? {
        // Respect "Uncaught crashes only" toggle (except explicit diagnostic test events).
        val isDiagnosticTest = event.getTag("diagnostic_test") == "true"
        if (!config.captureNonFatalErrors && !event.isCrashed && !isDiagnosticTest) {
            return null
        }

        // Respect Wi-Fi / unmetered-only upload preference.
        if (config.wifiOnlyUploads && !callbacks.isUnmeteredNetwork()) {
            return null
        }

        val throwable = event.throwable

        // 1. Drop coroutine cancellations
        if (throwable is kotlinx.coroutines.CancellationException) return null

        // 2. Drop expected ADB connection failures (transient or user-induced)
        if (throwable is java.io.EOFException ||
            throwable is java.net.SocketException ||
            throwable is java.net.SocketTimeoutException ||
            throwable is java.net.ConnectException ||
            throwable is javax.net.ssl.SSLException ||
            throwable?.javaClass?.simpleName == "AdbKeyException" ||
            throwable?.javaClass?.simpleName == "AdbInvalidPairingCodeException"
        ) {
            return null
        }

        // 3. Drop "Not an attached client" SecurityExceptions / IllegalStateExceptions
        if (throwable is SecurityException && throwable.message?.contains("is not an attached client") == true) {
            return null
        }
        if (!event.isCrashed &&
            throwable is IllegalStateException &&
            throwable.message?.contains("Not an attached client") == true
        ) {
            return null
        }

        // 4. Drop FileNotFoundException for last_crash.txt
        if (throwable is java.io.FileNotFoundException &&
            throwable.message?.contains("last_crash") == true
        ) {
            return null
        }

        // 5. Drop BackgroundServiceStartNotAllowedException / background start refusals
        val simpleName = throwable?.javaClass?.simpleName ?: ""
        if (simpleName == "BackgroundServiceStartNotAllowedException" ||
            (
                throwable is IllegalStateException &&
                    (
                        throwable.message?.contains("startForegroundService") == true ||
                            throwable.message?.contains("Not allowed to start service") == true
                    )
            )
        ) {
            return null
        }

        val message = throwable?.message ?: ""

        // 6. Drop hardware-keystore failures
        if (simpleName == "KeyStoreException" ||
            (simpleName == "ProviderException" && message.contains("eystore")) ||
            message.contains("AndroidKeyStore is unusable") ||
            message.contains("Keystore operation failed")
        ) {
            return null
        }

        // 7. Drop device-storage failures
        if (simpleName == "SQLiteFullException" ||
            simpleName == "SQLiteDiskIOException" ||
            message.contains("ENOSPC") ||
            message.contains("No space left on device") ||
            message.contains("disk I/O error")
        ) {
            return null
        }

        // 8. Drop OEM WifiInfo-redaction SecurityException
        if (throwable is SecurityException &&
            (message.contains("ACCESS_WIFI_STATE") || message.contains("getNetworkCapabilities"))
        ) {
            return null
        }

        // 9. Drop SQLiteCantOpenDatabaseException / direct-boot wrapped exceptions
        if (simpleName == "SQLiteCantOpenDatabaseException" &&
            throwable?.message?.contains("doesn't exist") == true
        ) {
            return null
        }
        val causes = generateSequence(throwable) { it.cause }.take(8).toList()
        if (!event.isCrashed &&
            causes.any {
                (it.javaClass.simpleName == "SQLiteCantOpenDatabaseException" && it.message?.contains("doesn't exist") == true) ||
                    it.message?.contains("direct boot") == true
            }
        ) {
            return null
        }

        // 10. Drop Hardware Keystore failures
        if (throwable is java.security.KeyStoreException ||
            throwable is java.security.UnrecoverableKeyException ||
            simpleName == "KeyPermanentlyInvalidatedException"
        ) {
            return null
        }

        // 11. Drop DeadObjectException from binder IPC
        if (throwable is android.os.DeadObjectException || simpleName == "DeadObjectException") {
            return null
        }
        if (!event.isCrashed && causes.any { it is android.os.DeadObjectException }) {
            return null
        }

        // 12. Drop SecurityException for non-changeable system permissions
        if (throwable is SecurityException &&
            throwable.message?.contains("is not a changeable permission type") == true
        ) {
            return null
        }

        // 13-15. Dedup, per-session cap, and daily quota cap (skipped for manual diagnostic test)
        if (!isDiagnosticTest) {
            val eventTag = event.exceptions?.firstOrNull()?.type ?: simpleName.ifEmpty { "Error" }
            val eventMsg = event.exceptions?.firstOrNull()?.value ?: event.message?.formatted ?: message
            if (!callbacks.shouldSendDeduped(eventTag, eventMsg)) return null
            if (sessionEventCount.incrementAndGet() > MAX_EVENTS_PER_SESSION) return null
            if (!callbacks.checkDailyLimitAndIncrement()) return null
        }

        // Attach release build tags
        event.setTag("version_name", config.versionName)
        event.setTag("version_code", config.versionCode.toString())
        event.setTag("build_type", if (config.isDebug) "debug" else "release")

        // Attach optional OEM/device diagnostic tags only when user opted in
        if (config.includeDeviceDiagnosticTags) {
            runCatching {
                callbacks.collectDiagnosticTags().forEach { (k, v) -> event.setTag(k, v) }
            }
        }

        // Scrub PII from messages and exception values
        event.message?.let { m ->
            m.formatted = callbacks.scrub(m.formatted)
            m.message = callbacks.scrub(m.message)
        }
        event.exceptions?.forEach { ex ->
            ex.value = callbacks.scrub(ex.value)
        }

        // Record scrubbed payload preview for Developer Options transparency inspector
        lastScrubbedPayload = buildPayloadPreview(event)

        // Stamp local crash file with remote event ID for sentry-gh-sync.yml
        if (event.isCrashed) {
            event.eventId?.let { callbacks.onCrashEventCaptured(it.toString()) }
        }

        return event
    }

    private fun buildPayloadPreview(event: SentryEvent): String =
        buildString {
            appendLine("Event ID: ${event.eventId}")
            appendLine("Level: ${event.level}")
            appendLine("Crashed: ${event.isCrashed}")
            appendLine("Release: ${event.release}")
            event.message?.formatted?.let { appendLine("Message: $it") }
            event.exceptions?.firstOrNull()?.let { ex ->
                appendLine("Exception: ${ex.type}: ${ex.value}")
            }
            val tags = event.tags
            if (!tags.isNullOrEmpty()) {
                appendLine("Tags:")
                tags.forEach { (k, v) -> appendLine("  $k = $v") }
            }
            val crumbs = event.breadcrumbs
            appendLine("Breadcrumbs attached: ${crumbs?.size ?: 0}")
        }.trimEnd()

    private class SentrySpanAdapter(
        private val span: ISpan,
    ) : TelemetrySpan {
        override fun setTag(
            key: String,
            value: String,
        ) {
            span.setTag(key, value)
        }

        override fun finish(ok: Boolean) {
            span.finish(if (ok) SpanStatus.OK else SpanStatus.INTERNAL_ERROR)
        }
    }

    private fun TelemetryLevel.toSentryLevel(): SentryLevel =
        when (this) {
            TelemetryLevel.DEBUG -> SentryLevel.DEBUG
            TelemetryLevel.INFO -> SentryLevel.INFO
            TelemetryLevel.WARNING -> SentryLevel.WARNING
            TelemetryLevel.ERROR -> SentryLevel.ERROR
            TelemetryLevel.FATAL -> SentryLevel.FATAL
        }

    companion object {
        private const val MAX_EVENTS_PER_SESSION = 5
    }
}
