package af.shizuku.manager.plugin

import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64

class PluginSignatureVerifierTest {
    private fun generateKeyPair(): Pair<Ed25519PrivateKeyParameters, Ed25519PublicKeyParameters> {
        val gen = Ed25519KeyPairGenerator()
        gen.init(Ed25519KeyGenerationParameters(SecureRandom()))
        val kp = gen.generateKeyPair()
        return (kp.private as Ed25519PrivateKeyParameters) to (kp.public as Ed25519PublicKeyParameters)
    }

    private fun sign(
        payload: ByteArray,
        priv: Ed25519PrivateKeyParameters,
    ): String {
        val signer = Ed25519Signer()
        signer.init(true, priv)
        signer.update(payload, 0, payload.size)
        return Base64.getEncoder().encodeToString(signer.generateSignature())
    }

    @Test
    fun `valid Ed25519 signature verifies and tampered payload fails`() {
        val (priv, pub) = generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(pub.encoded)
        val payload = "shizuku-sentry-spp-bundle-bytes".toByteArray()
        val sigB64 = sign(payload, priv)

        assertTrue(PluginSignatureVerifier.verifyEd25519(payload, sigB64, pubB64))

        val tampered = "shizuku-sentry-spp-bundle-byteX".toByteArray()
        assertFalse(PluginSignatureVerifier.verifyEd25519(tampered, sigB64, pubB64))
    }

    @Test
    fun `signature from different key is rejected`() {
        val (priv1, _) = generateKeyPair()
        val (_, pub2) = generateKeyPair()
        val payload = "official-plugin".toByteArray()
        val sig1 = sign(payload, priv1)
        val pub2B64 = Base64.getEncoder().encodeToString(pub2.encoded)

        assertFalse(PluginSignatureVerifier.verifyEd25519(payload, sig1, pub2B64))
    }

    @Test
    fun `sha256 matches known test vector`() {
        val hex = PluginSignatureVerifier.sha256Hex("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)
    }

    private fun msg(
        version: String = "1.0.0",
        entry: String = "a.B",
        sha: String = "ab".repeat(32),
    ) = PluginSignatureVerifier.signedMessage("p.id", version, 1, PluginRuntime.DEX, entry, 0, sha, listOf("b", "a"))

    @Test
    fun `signature covers descriptor fields and artifact hash`() {
        val (priv, pub) = generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(pub.encoded)
        val sig = sign(msg(), priv)

        assertTrue(PluginSignatureVerifier.verifyEd25519(msg(), sig, pubB64))
        assertFalse(PluginSignatureVerifier.verifyEd25519(msg(version = "9.9.9"), sig, pubB64))
        assertFalse(PluginSignatureVerifier.verifyEd25519(msg(entry = "evil.C"), sig, pubB64))
        assertFalse(PluginSignatureVerifier.verifyEd25519(msg(sha = "cd".repeat(32)), sig, pubB64))
    }

    @Test
    fun `empty key or signature fails closed`() {
        val (priv, pub) = generateKeyPair()
        val sig = sign(msg(), priv)
        assertFalse(PluginSignatureVerifier.verifyEd25519(msg(), sig, ""))
        assertFalse(PluginSignatureVerifier.verifyEd25519(msg(), "", Base64.getEncoder().encodeToString(pub.encoded)))
    }

    @Test
    fun `verifySha256 rejects empty expected hash`() {
        val f =
            java.io.File
                .createTempFile("plug", ".bin")
                .apply { writeText("x") }
        assertFalse(PluginSignatureVerifier.verifySha256(f, ""))
        f.delete()
    }
}
