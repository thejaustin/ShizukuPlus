package af.shizuku.telemetry

import android.content.Context

/**
 * Contract implemented by optional telemetry/crash-reporting plugins (such as `:plugin-sentry`).
 *
 * The host app (`:manager`) depends only on `:telemetry-api`, keeping zero tracker SDK classes
 * in the base APK.
 */
interface TelemetryPlugin {
    val id: String
    val displayName: String

    /**
     * Initializes the plugin with the user's chosen [config]. Returns true if active.
     */
    fun initialize(
        context: Context,
        config: TelemetryConfig,
        callbacks: TelemetryHostCallbacks,
    ): Boolean

    /**
     * Flushes/closes any active telemetry session and detaches log/crash hooks.
     */
    fun shutdown()

    fun isEnabled(): Boolean

    fun addBreadcrumb(
        message: String,
        category: String? = null,
        level: TelemetryLevel = TelemetryLevel.INFO,
    )

    fun captureException(throwable: Throwable)

    fun captureServerEvent(
        tag: String,
        message: String,
        level: TelemetryLevel,
        stacktrace: String?,
    )

    fun startSpan(
        operation: String,
        description: String,
    ): TelemetrySpan?

    /**
     * Sends a diagnostic test event (Developer Options) and returns its remote event ID, or null.
     */
    fun sendTestEvent(): String?

    /**
     * Returns a human-readable representation of the most recent scrubbed event payload for
     * transparency inspection in Developer Options.
     */
    fun getLastScrubbedPayload(): String?
}

/**
 * Default no-op implementation used whenever no telemetry plugin is installed or enabled.
 */
object NoOpTelemetryPlugin : TelemetryPlugin {
    override val id: String = "noop"
    override val displayName: String = "Disabled"

    override fun initialize(
        context: Context,
        config: TelemetryConfig,
        callbacks: TelemetryHostCallbacks,
    ): Boolean = false

    override fun shutdown() = Unit

    override fun isEnabled(): Boolean = false

    override fun addBreadcrumb(
        message: String,
        category: String?,
        level: TelemetryLevel,
    ) = Unit

    override fun captureException(throwable: Throwable) = Unit

    override fun captureServerEvent(
        tag: String,
        message: String,
        level: TelemetryLevel,
        stacktrace: String?,
    ) = Unit

    override fun startSpan(
        operation: String,
        description: String,
    ): TelemetrySpan? = null

    override fun sendTestEvent(): String? = null

    override fun getLastScrubbedPayload(): String? = null
}
