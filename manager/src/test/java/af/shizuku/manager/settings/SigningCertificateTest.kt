package af.shizuku.manager.settings

import android.app.Application
import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SigningCertificateTest {
    // Public certificate from a disposable test key. The key is never used by the application.
    private val publicDer = Base64.decode("MIIBdzCCAR6gAwIBAgIUPQcF94ZlSzZHcinEsEwMLTQPDEIwCgYIKoZIzj0EAwIwIjEgMB4GA1UEAwwXU2hpenVrdSBlbnJvbGxtZW50IHRlc3QwHhcNMjYxMTI5MTQzNTU3WhcNMjYxMjI5MTQzNTU3WjAiMSAwHgYDVQQDDBdTaGl6dWt1IGVucm9sbG1lbnQgdGVzdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABBa+UQNorPxThiFG7Lx3c5/yHfQqj4Cud6vF2Wv2XLFrfDVq6KcWqW4AWGVQiWxO4tu6yJqy92fVFwtE5ADW7QqjMjAwMB0GA1UdDgQWBBSg5ybzmkiS0XEP8UOTJlUf349Z9TAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0cAMEQCIHlbdSuM249YhQU8GbpdUn0ggzrCMlSHf04B8jr+659wAiBUxIdbUQDCOz78D9WX0e0KZ2NZUukNF8oF5ebt8RRPDA==", Base64.DEFAULT)
    private val expected = "d67691ac0eadd6f4fb072843da5dc9bfd3dceb599065af96371996acd8e90859"
    private val pem = "-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(publicDer, Base64.DEFAULT) + "-----END CERTIFICATE-----"

    @Test
    fun equivalentPublicFormatsMatchTheInstalledSignerDigest() {
        assertEquals(expected, SigningCertificate.fingerprint(publicDer.inputStream()))
        assertEquals(expected, SigningCertificate.fingerprint(pem.byteInputStream()))
        assertEquals(expected, SigningCertificate.display(expected).replace(":", "").lowercase())
    }

    @Test
    fun rejectsKeystoresPrivateKeyLabelsAndBundles() {
        for (invalid in listOf(pem.replace("CERTIFICATE", "PRIVATE KEY"), pem + "\n" + pem, "not a certificate")) {
            assertThrows(Exception::class.java) { SigningCertificate.fingerprint(invalid.byteInputStream()) }
        }
        val container = KeyStore.getInstance("PKCS12")
        container.load(null, null)
        container.setCertificateEntry("public-test-cert", CertificateFactory.getInstance("X.509").generateCertificate(publicDer.inputStream()))
        val encoded = ByteArrayOutputStream().also { container.store(it, charArrayOf()) }.toByteArray()
        assertThrows(Exception::class.java) { SigningCertificate.fingerprint(encoded.inputStream()) }
        assertThrows(Exception::class.java) { SigningCertificate.fingerprint((publicDer + 0.toByte()).inputStream()) }
        assertThrows(Exception::class.java) { SigningCertificate.fingerprint(ByteArray(65537).inputStream()) }
    }
}
