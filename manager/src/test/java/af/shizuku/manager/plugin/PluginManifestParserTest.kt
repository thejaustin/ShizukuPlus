package af.shizuku.manager.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginManifestParserTest {
    @Test
    fun `parses both official dex and community js plugins`() {
        val json =
            """
            {
              "schemaVersion": 1,
              "plugins": [
                {
                  "id": "af.shizuku.plugin.sentry",
                  "name": "Sentry Crash Reporting",
                  "summary": "Optional crash diagnostics",
                  "version": "1.0.0",
                  "versionCode": 1,
                  "minAppVersionCode": 2551,
                  "runtime": "dex",
                  "trustTier": "official",
                  "artifactUrl": "https://example.com/shizuku-sentry.spp",
                  "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "signature": "sig==",
                  "sizeBytes": 123456,
                  "permissions": ["network", "uncaught_exceptions"],
                  "entryClass": "af.shizuku.plugin.sentry.SentryTelemetryPlugin"
                },
                {
                  "id": "community.hello.js",
                  "name": "Hello JS",
                  "version": "0.2.0",
                  "runtime": "js",
                  "trustTier": "community",
                  "artifactUrl": "https://example.com/hello.sjs"
                }
              ]
            }
            """.trimIndent()

        val list = PluginManifestParser.parseRepositoryManifest(json, "https://example.com/plugins.json")
        assertEquals(2, list.size)

        val sentry = list[0]
        assertEquals(PluginRuntime.DEX, sentry.runtime)
        assertEquals(PluginTrustTier.OFFICIAL, sentry.trustTier)
        assertEquals(2, sentry.permissions.size)
        assertEquals("af.shizuku.plugin.sentry.SentryTelemetryPlugin", sentry.entryClass)

        val js = list[1]
        assertEquals(PluginRuntime.JS, js.runtime)
        assertEquals(PluginTrustTier.COMMUNITY, js.trustTier)
    }

    @Test
    fun `unknown runtime is rejected instead of defaulting to js`() {
        val json =
            """{"plugins":[{"id":"x.y","artifactUrl":"https://e.com/a","runtime":"wasm"}]}"""
        assertEquals(0, PluginManifestParser.parseRepositoryManifest(json, "https://e.com").size)
        assertEquals(null, PluginRuntime.fromWire("wasm"))
        assertEquals(null, PluginRuntime.fromWire(null))
    }
}
