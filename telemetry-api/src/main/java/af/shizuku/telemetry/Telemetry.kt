package af.shizuku.telemetry

/**
 * Process-wide telemetry facade used by `:manager`.
 *
 * Defaults to [NoOpTelemetryPlugin] so the base app performs zero telemetry unless an optional
 * signed plugin is explicitly installed and enabled by the user. All calls are guarded so a
 * faulty plugin can never crash the host app.
 */
object Telemetry {
    @Volatile
    private var plugin: TelemetryPlugin = NoOpTelemetryPlugin

    fun attach(newPlugin: TelemetryPlugin) {
        val previous = plugin
        if (previous !== newPlugin && previous !== NoOpTelemetryPlugin) {
            runCatching { previous.shutdown() }
        }
        plugin = newPlugin
    }

    fun detach() {
        val previous = plugin
        plugin = NoOpTelemetryPlugin
        if (previous !== NoOpTelemetryPlugin) {
            runCatching { previous.shutdown() }
        }
    }

    fun activePluginId(): String? =
        plugin.takeIf { it !== NoOpTelemetryPlugin && runCatching { it.isEnabled() }.getOrDefault(false) }?.id

    fun isActive(): Boolean = runCatching { plugin.isEnabled() }.getOrDefault(false)

    fun addBreadcrumb(
        message: String,
        category: String? = null,
        level: TelemetryLevel = TelemetryLevel.INFO,
    ) {
        runCatching { plugin.addBreadcrumb(message, category, level) }
    }

    fun captureException(throwable: Throwable) {
        runCatching { plugin.captureException(throwable) }
    }

    fun captureServerEvent(
        tag: String,
        message: String,
        level: TelemetryLevel,
        stacktrace: String?,
    ) {
        runCatching { plugin.captureServerEvent(tag, message, level, stacktrace) }
    }

    fun startSpan(
        operation: String,
        description: String,
    ): TelemetrySpan? = runCatching { plugin.startSpan(operation, description) }.getOrNull()

    fun sendTestEvent(): String? = runCatching { plugin.sendTestEvent() }.getOrNull()

    fun getLastScrubbedPayload(): String? = runCatching { plugin.getLastScrubbedPayload() }.getOrNull()
}
