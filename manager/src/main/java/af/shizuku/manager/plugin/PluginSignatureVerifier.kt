package af.shizuku.manager.plugin

import android.util.Base64
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.security.MessageDigest

/**
 * Cryptographic integrity and authenticity verification for downloaded `.spp` (DEX) and `.sjs` (JS)
 * plugin bundles.
 *
 * Uses BouncyCastle Ed25519 (already bundled in `:manager`) so signature verification works
 * identically across API 24–37 without depending on platform API 33+ Ed25519 providers.
 */
object PluginSignatureVerifier {
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /**
     * Canonical bytes covered by the Ed25519 signature: every descriptor field that influences
     * what is installed/loaded, plus the artifact SHA-256 (which binds the bundle itself).
     * Publishers must sign exactly this UTF-8 string.
     */
    fun signedMessage(
        id: String,
        version: String,
        versionCode: Int,
        runtime: PluginRuntime,
        entryClass: String,
        minAppVersionCode: Int,
        sha256Hex: String,
        permissions: List<String>,
    ): ByteArray =
        listOf(
            "shizuku-plugin-v1",
            "id=$id",
            "version=$version",
            "versionCode=$versionCode",
            "runtime=${runtime.wireValue}",
            "entryClass=$entryClass",
            "minAppVersionCode=$minAppVersionCode",
            "sha256=${sha256Hex.trim().lowercase()}",
            "permissions=${permissions.sorted().joinToString(",")}",
        ).joinToString("\n").toByteArray(Charsets.UTF_8)

    fun verifySha256(
        file: File,
        expectedHex: String,
    ): Boolean {
        val normalized = expectedHex.trim().lowercase()
        if (normalized.length != 64) return false
        return sha256Hex(file).equals(normalized, ignoreCase = true)
    }

    /**
     * Verifies a Base64-encoded 64-byte Ed25519 signature over [file] against a Base64-encoded
     * 32-byte raw Ed25519 public key.
     */
    fun verifyEd25519(
        file: File,
        signatureBase64: String,
        publicKeyBase64: String,
    ): Boolean = verifyEd25519(file.readBytes(), signatureBase64, publicKeyBase64)

    fun verifyEd25519(
        payload: ByteArray,
        signatureBase64: String,
        publicKeyBase64: String,
    ): Boolean {
        return try {
            val pubBytes = decodeBase64(publicKeyBase64) ?: return false
            val sigBytes = decodeBase64(signatureBase64) ?: return false
            if (pubBytes.size != 32 || sigBytes.size != 64) return false

            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(pubBytes, 0))
            signer.update(payload, 0, payload.size)
            signer.verifySignature(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun decodeBase64(value: String): ByteArray? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        return try {
            // Works both on Android runtime and plain JVM unit tests
            try {
                Base64.decode(trimmed, Base64.DEFAULT)
            } catch (_: RuntimeException) {
                java.util.Base64
                    .getDecoder()
                    .decode(trimmed)
            }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            // Android 7 has no java.util.Base64: a damaged signature ends up here.
            null
        }
    }
}
