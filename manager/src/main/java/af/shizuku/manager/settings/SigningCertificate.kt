package af.shizuku.manager.settings

import af.shizuku.common.util.TrustedSigners
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

internal object SigningCertificate {
    private const val MAX_CERT_BYTES = 64 * 1024
    private val pemCertificate = Regex("""-----BEGIN CERTIFICATE-----[\r\n]+[A-Za-z0-9+/=\r\n]+-----END CERTIFICATE-----""")

    /** Read exactly one public X.509 certificate. Reject containers, trailing data and extra PEM blocks. */
    fun fingerprint(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_CERT_BYTES)
            bytes.write(buffer, 0, count)
        }
        val data = bytes.toByteArray()
        require(data.isNotEmpty())
        val certificateBytes =
            if (data.first() == 0x30.toByte()) {
                data
            } else {
                val pem = data.toString(Charsets.US_ASCII).trim()
                require(pemCertificate.matches(pem))
                val body = pem.removePrefix("-----BEGIN CERTIFICATE-----").removeSuffix("-----END CERTIFICATE-----")
                android.util.Base64.decode(body, android.util.Base64.DEFAULT)
            }
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(certificateBytes.inputStream()) as X509Certificate
        val der = cert.encoded
        require(der.contentEquals(certificateBytes))
        return requireNotNull(TrustedSigners.sha256Hex(der))
    }

    fun display(digest: String): String = digest.uppercase().chunked(2).joinToString(":")
}
