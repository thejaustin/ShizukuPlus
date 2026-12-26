package af.shizuku.telemetry

/**
 * Runtime configuration passed from the host app (`:manager`) into a dynamically loaded
 * [TelemetryPlugin]. Every privacy-sensitive capability has an explicit boolean toggle so
 * users can control exactly what leaves their device.
 */
data class TelemetryConfig(
    /** Empty string lets the plugin use its built-in default DSN; non-empty overrides it (dev option). */
    val customDsn: String = "",
    val release: String,
    val dist: String,
    val environment: String,
    val appVariant: String,
    val versionName: String,
    val versionCode: Int,
    val isDebug: Boolean,
    val captureNonFatalErrors: Boolean = true,
    val enableSessionTracking: Boolean = false,
    val enableBreadcrumbs: Boolean = true,
    val enableUserInteractionBreadcrumbs: Boolean = true,
    val enableAnrDetection: Boolean = true,
    val includeDeviceDiagnosticTags: Boolean = true,
    val wifiOnlyUploads: Boolean = false,
    /** Id of the uploaded R8 mapping that makes this build's stack traces readable. */
    val mappingUuid: String = "",
)

enum class TelemetryLevel {
    DEBUG,
    INFO,
    WARNING,
    ERROR,
    FATAL,
}

interface TelemetrySpan {
    fun setTag(
        key: String,
        value: String,
    )

    fun finish(ok: Boolean = true)
}

/**
 * Host-provided helpers so telemetry plugins reuse the host app's PII scrubber, quota/dedup
 * guards, local crash file stamping, and OEM diagnostic tags without duplicating logic.
 */
interface TelemetryHostCallbacks {
    fun scrub(text: String?): String?

    fun shouldSendDeduped(
        tag: String,
        message: String,
    ): Boolean

    fun checkDailyLimitAndIncrement(): Boolean

    fun isQuotaReached(): Boolean

    fun collectDiagnosticTags(): Map<String, String>

    fun onCrashEventCaptured(eventId: String)

    fun isUnmeteredNetwork(): Boolean
}
