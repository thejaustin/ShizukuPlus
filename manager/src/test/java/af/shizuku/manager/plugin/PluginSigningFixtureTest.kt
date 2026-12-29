package af.shizuku.manager.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-checks tools/plugin-sign/sign_plugin.py against the app: the fixture under
 * src/test/resources/plugin-signing/ was produced by the tool with a TEST-only key
 * (never a real release key). If either side changes the signed payload, this fails.
 */
class PluginSigningFixtureTest {
    // Gradle runs unit tests with the module directory as working dir; read the fixture straight
    // from source so it does not depend on how AGP packages test resources.
    private fun res(name: String): ByteArray {
        val dir = java.io.File("src/test/resources/plugin-signing")
        return java.io.File(dir, name).readBytes()
    }

    private val artifact = res("artifact.bin")
    private val pubKey = String(res("TEST_public_key.txt")).trim()
    private val expectedPayload = String(res("expected-payload.txt"), Charsets.UTF_8)
    private val descriptor =
        PluginManifestParser
            .parseRepositoryManifest("""{"plugins":[${String(res("manifest-entry.json"))}]}""", "test")
            .single()

    private fun message(
        d: PluginDescriptor = descriptor,
        sha: String = d.sha256,
    ): ByteArray =
        // Same inputs PluginManager.install uses: DEX plugins sign the pinned entry class.
        PluginSignatureVerifier.signedMessage(
            d.id,
            d.version,
            d.versionCode,
            d.runtime,
            if (d.runtime == PluginRuntime.DEX) PluginManager.SENTRY_ENTRY_CLASS else d.entryClass,
            d.minAppVersionCode,
            sha,
            d.permissions,
        )

    private fun accepts(
        d: PluginDescriptor = descriptor,
        sha: String = d.sha256,
        sig: String = descriptor.signature,
    ) = PluginSignatureVerifier.verifyEd25519(message(d, sha), sig, pubKey)

    @Test
    fun `payload matches the text exported by the python tool`() {
        assertEquals(expectedPayload, String(message(), Charsets.UTF_8))
    }

    @Test
    fun `artifact hash matches the fixture manifest`() {
        assertEquals(descriptor.sha256, PluginSignatureVerifier.sha256Hex(artifact))
    }

    @Test
    fun `fixture signature is accepted`() {
        assertTrue(accepts())
    }

    @Test
    fun `changing any descriptor field is rejected`() {
        val d = descriptor
        assertFalse(accepts(d.copy(id = "af.shizuku.plugin.other")))
        assertFalse(accepts(d.copy(version = "1.2.4")))
        assertFalse(accepts(d.copy(versionCode = d.versionCode + 1)))
        assertFalse(accepts(d.copy(runtime = PluginRuntime.JS)))
        assertFalse(accepts(d.copy(entryClass = "evil.Entry", runtime = PluginRuntime.JS)))
        assertFalse(accepts(d.copy(minAppVersionCode = d.minAppVersionCode + 1)))
        assertFalse(accepts(d.copy(permissions = d.permissions + "extra")))
        assertFalse(accepts(d.copy(permissions = d.permissions.drop(1))))
    }

    @Test
    fun `permission order does not matter`() {
        assertTrue(accepts(descriptor.copy(permissions = descriptor.permissions.reversed())))
    }

    @Test
    fun `changing an artifact byte is rejected`() {
        val tampered = artifact.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val tamperedSha = PluginSignatureVerifier.sha256Hex(tampered)
        assertFalse(tamperedSha == descriptor.sha256)
        assertFalse(accepts(sha = tamperedSha))
    }
}
