package af.shizuku.manager.harness

import af.shizuku.manager.adb.*
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date

class AdbServerPinTest {
    private var boot: String? = "1"
    private val pins = PreferenceAdbServerPinStore(FakePrefs()) { boot }

    private fun trust(
        cert: X509Certificate = first,
        expectedPin: String? = null,
    ) =
        PinnedAdbServerTrustManager(pins, expectedPin).also { it.checkServerTrusted(arrayOf(cert), "RSA") }

    @Test fun pinIsSha256OfSubjectPublicKeyInfo() {
        assertEquals(64, AdbServerPin.of(first).length)
        assertEquals(AdbServerPin.of(first), AdbServerPin.of(renewed))
        assertFalse(first.encoded.contentEquals(renewed.encoded))
        assertNotEquals(AdbServerPin.of(first), AdbServerPin.of(other))
    }

    @Test fun pinIsStoredOnlyAfterCnxn() {
        val tm = trust()
        assertNull(pins.connectPin)
        tm.commitFirstUse()
        assertEquals(AdbServerPin.of(first), pins.connectPin)
        trust(renewed).commitFirstUse()
        assertThrows(CertificateException::class.java) { trust(other) }
    }

    @Test fun emptyChainIsRefused() {
        assertThrows(CertificateException::class.java) {
            PinnedAdbServerTrustManager(pins).checkServerTrusted(emptyArray(), "RSA")
        }
    }

    @Test fun unknownBootHidesPinButStillEnforcesRecordedKey() {
        trust().commitFirstUse()
        boot = null
        assertNull(pins.connectPin)
        assertThrows(CertificateException::class.java) { trust(other) }
        boot = "2"
        assertNull(pins.connectPin)
        trust(other).commitFirstUse()
        assertThrows(CertificateException::class.java) { trust() }
    }

    @Test fun interactiveChangeIsNotStoredUntilCnxn() {
        trust().commitFirstUse()
        val tm = trust(other, AdbServerPin.of(other))
        assertEquals(AdbServerPin.of(first), pins.connectPin)
        tm.commitFirstUse()
        assertEquals(AdbServerPin.of(other), pins.connectPin)
    }

    @Test fun confirmedPinStillRequiredWhenStoredPinWasCleared() {
        trust().commitFirstUse()
        pins.clear()
        assertThrows(CertificateException::class.java) { trust(first, AdbServerPin.of(other)) }
        assertNull(pins.connectPin)
        trust(other, AdbServerPin.of(other)).commitFirstUse()
        assertEquals(AdbServerPin.of(other), pins.connectPin)
    }

    @Test fun refusalRetainsPresentedFingerprint() {
        trust().commitFirstUse()
        val tm = PinnedAdbServerTrustManager(pins)
        assertThrows(CertificateException::class.java) { tm.checkServerTrusted(arrayOf(other), "RSA") }
        assertEquals(AdbServerPin.of(other), tm.seenPin)
        tm.commitFirstUse()
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun concurrentDifferentFirstUseCannotOverwriteWinner() {
        val a = trust()
        val b = trust(other)
        a.commitFirstUse()
        assertThrows(AdbServerCertChangedException::class.java) { b.commitFirstUse() }
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun restartInvalidatesInFlightHandshake() {
        val tm = trust()
        pins.clear()
        assertThrows(AdbServerCertChangedException::class.java) { tm.commitFirstUse() }
        assertNull(pins.connectPin)
    }

    @Test fun changedBootInvalidatesInFlightHandshake() {
        val tm = trust()
        boot = "2"
        assertThrows(AdbServerCertChangedException::class.java) { tm.commitFirstUse() }
    }

    @Test fun requiredKeyRemainsRequiredAfterStoreClears() {
        trust().commitFirstUse()
        val required = AdbServerPin.of(first)
        pins.clear()
        val refused = PinnedAdbServerTrustManager(pins, requiredPin = required)
        assertThrows(CertificateException::class.java) { refused.checkServerTrusted(arrayOf(other), "RSA") }
        assertTrue(refused.mismatchSeen)
        assertNull(pins.connectPin)
        val matching = PinnedAdbServerTrustManager(pins, requiredPin = required)
        matching.checkServerTrusted(arrayOf(first), "RSA")
        matching.commitFirstUse()
        assertEquals(required, pins.connectPin)
    }

    @Test fun commitWhileBootUnknownPreservesRecordedBootBinding() {
        trust().commitFirstUse()
        boot = null
        trust(renewed).commitFirstUse()
        boot = "1"
        assertEquals(AdbServerPin.of(first), pins.connectPin)
        assertThrows(CertificateException::class.java) { trust(other) }
        boot = "2"
        assertNull(pins.connectPin)
        trust(other).commitFirstUse()
        assertEquals(AdbServerPin.of(other), pins.connectPin)
    }

    @Test fun pinRecordedWhileBootUnknownIsEnforcedWhenBootBecomesAvailable() {
        boot = null
        trust().commitFirstUse()
        boot = "1"
        assertNull(pins.connectPin)
        assertThrows(CertificateException::class.java) { trust(other) }
        trust(renewed).commitFirstUse()
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun staleInteractiveReplacementRejectedAfterPinReturnsToOriginal() {
        trust(first).commitFirstUse()
        val stale = trust(other, AdbServerPin.of(other))
        trust(third, AdbServerPin.of(third)).commitFirstUse()
        trust(first, AdbServerPin.of(first)).commitFirstUse()
        assertThrows(AdbServerCertChangedException::class.java) { stale.commitFirstUse() }
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun parallelConnectionsToAlreadyPinnedKeyBothCommit() {
        trust(first).commitFirstUse()
        val a = trust(first)
        val b = trust(renewed)
        a.commitFirstUse()
        b.commitFirstUse()
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun parallelFirstUseConnectionsToSameKeyBothCommit() {
        val a = trust(first)
        val b = trust(renewed)
        a.commitFirstUse()
        b.commitFirstUse()
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun firstUseCommitRejectedAfterClearAndRecommit() {
        val stale = trust(first)
        trust(first).commitFirstUse()
        pins.clear()
        trust(first).commitFirstUse()
        assertThrows(AdbServerCertChangedException::class.java) { stale.commitFirstUse() }
        assertEquals(AdbServerPin.of(first), pins.connectPin)
    }

    @Test fun changedPinWhileBootIdUnavailableDropsStaleBootTag() {
        trust(first).commitFirstUse()
        boot = null
        trust(other, expectedPin = AdbServerPin.of(other)).commitFirstUse()
        boot = "boot-2"
        assertEquals(AdbServerPin.of(other), pins.snapshot().pin)
        assertThrows(CertificateException::class.java) {
            PinnedAdbServerTrustManager(pins).checkServerTrusted(arrayOf(third), "RSA")
        }
    }

    @Test fun requiredKeyDoesNotApproveReplacingAnotherRecordedKey() {
        trust(other).commitFirstUse()
        val required = PinnedAdbServerTrustManager(pins, requiredPin = AdbServerPin.of(first))
        assertThrows(CertificateException::class.java) { required.checkServerTrusted(arrayOf(first), "RSA") }
        assertEquals(AdbServerPin.of(other), pins.connectPin)
    }

    companion object {
        private val pair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }

        private fun cert(
            serial: Long,
            sameKey: Boolean,
        ): X509Certificate {
            val key = if (sameKey) pair else KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=adbd")
            val encoded =
                JcaX509v3CertificateBuilder(name, java.math.BigInteger.valueOf(serial), Date(0), Date(4_000_000_000_000L), name, key.public)
                    .build(JcaContentSignerBuilder("SHA256withRSA").build(key.private))
                    .encoded
            return java.security.cert.CertificateFactory
                .getInstance("X.509")
                .generateCertificate(encoded.inputStream()) as X509Certificate
        }

        private val first by lazy { cert(1, true) }
        private val renewed by lazy { cert(2, true) }
        private val other by lazy { cert(3, false) }
        private val third by lazy { cert(4, false) }
    }
}
