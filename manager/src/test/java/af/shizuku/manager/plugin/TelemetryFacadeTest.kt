package af.shizuku.manager.plugin

import af.shizuku.telemetry.Telemetry
import af.shizuku.telemetry.TelemetryConfig
import af.shizuku.telemetry.TelemetryHostCallbacks
import af.shizuku.telemetry.TelemetryLevel
import af.shizuku.telemetry.TelemetryPlugin
import af.shizuku.telemetry.TelemetrySpan
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryFacadeTest {
    @After
    fun tearDown() {
        Telemetry.detach()
    }

    @Test
    fun `default state is inactive no-op`() {
        Telemetry.detach()
        assertFalse(Telemetry.isActive())
        assertNull(Telemetry.activePluginId())
        assertNull(Telemetry.sendTestEvent())
        Telemetry.addBreadcrumb("hello")
        Telemetry.captureException(RuntimeException("ignored"))
    }

    @Test
    fun `attach delegates calls and detach shuts down plugin`() {
        var shutdownCalled = false
        val breadcrumbs = mutableListOf<String>()
        val fake =
            object : TelemetryPlugin {
                override val id = "fake.plugin"
                override val displayName = "Fake"

                override fun initialize(
                    context: Context,
                    config: TelemetryConfig,
                    callbacks: TelemetryHostCallbacks,
                ) = true

                override fun shutdown() {
                    shutdownCalled = true
                }

                override fun isEnabled() = true

                override fun addBreadcrumb(
                    message: String,
                    category: String?,
                    level: TelemetryLevel,
                ) {
                    breadcrumbs.add(message)
                }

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

                override fun sendTestEvent() = "evt-123"

                override fun getLastScrubbedPayload() = "preview"
            }

        Telemetry.attach(fake)
        assertTrue(Telemetry.isActive())
        assertEquals("fake.plugin", Telemetry.activePluginId())
        Telemetry.addBreadcrumb("step-1")
        assertEquals(listOf("step-1"), breadcrumbs)
        assertEquals("evt-123", Telemetry.sendTestEvent())
        assertEquals("preview", Telemetry.getLastScrubbedPayload())

        Telemetry.detach()
        assertTrue(shutdownCalled)
        assertFalse(Telemetry.isActive())
    }

    @Test
    fun `faulty plugin throwing exceptions never crashes host`() {
        val throwing =
            object : TelemetryPlugin {
                override val id = "broken"
                override val displayName = "Broken"

                override fun initialize(
                    context: Context,
                    config: TelemetryConfig,
                    callbacks: TelemetryHostCallbacks,
                ) = error("boom")

                override fun shutdown() = error("boom")

                override fun isEnabled() = error("boom")

                override fun addBreadcrumb(
                    message: String,
                    category: String?,
                    level: TelemetryLevel,
                ) = error("boom")

                override fun captureException(throwable: Throwable) = error("boom")

                override fun captureServerEvent(
                    tag: String,
                    message: String,
                    level: TelemetryLevel,
                    stacktrace: String?,
                ) = error("boom")

                override fun startSpan(
                    operation: String,
                    description: String,
                ) = error("boom")

                override fun sendTestEvent() = error("boom")

                override fun getLastScrubbedPayload() = error("boom")
            }

        Telemetry.attach(throwing)
        assertFalse(Telemetry.isActive())
        Telemetry.addBreadcrumb("safe")
        Telemetry.captureException(IllegalStateException("safe"))
        assertNull(Telemetry.sendTestEvent())
        Telemetry.detach()
    }
}
