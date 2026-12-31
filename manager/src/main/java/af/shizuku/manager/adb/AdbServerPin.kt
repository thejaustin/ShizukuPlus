package af.shizuku.manager.adb

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.SettingsHelper
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.X509ExtendedTrustManager

/** The connect key lasts for one adbd process; its certificate is renewed on each handshake. */
object AdbServerPin {
    fun of(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02x".format(it) }

    fun store() = PreferenceAdbServerPinStore(ShizukuSettings.getPreferences()) { ShizukuSettings.getAdbPinBootCount() }

    private const val PENDING_PORT_KEY = "adb_server_pin_pending_port"
    private const val PENDING_BOOT_KEY = "adb_server_pin_pending_boot"

    var pendingPort: Int
        get() = ShizukuSettings.getPreferences().getInt(PENDING_PORT_KEY, -1)
        set(value) {
            ShizukuSettings
                .getPreferences()
                .edit()
                .putInt(PENDING_PORT_KEY, value)
                .putString(PENDING_BOOT_KEY, ShizukuSettings.getAdbPinBootCount())
                .commit()
        }

    /** The stored hint only if it belongs to this boot; a hint from another boot is ignored. */
    fun pendingPortForCurrentBoot(): Int {
        val prefs = ShizukuSettings.getPreferences()
        val port = prefs.getInt(PENDING_PORT_KEY, -1)
        if (port <= 0) return -1
        val boot = ShizukuSettings.getAdbPinBootCount()
        val recordedBoot = prefs.getString(PENDING_BOOT_KEY, null)
        return if (boot != null && recordedBoot != null && boot == recordedBoot) port else -1
    }

    fun clearPendingPort() {
        ShizukuSettings
            .getPreferences()
            .edit()
            .remove(PENDING_PORT_KEY)
            .remove(PENDING_BOOT_KEY)
            .commit()
    }

    /** Keep unchanged settings and listener-only Wi-Fi toggles from discarding a working pin. */
    fun putSetting(
        context: Context,
        setting: String,
        value: Int,
        write: (Context, String, Long) -> Boolean = SettingsHelper::putGlobalSafely,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean {
        val cr = context.contentResolver
        val before = Settings.Global.getInt(cr, setting, -1)
        val usb = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, -1)
        val pins = store()
        // Android 17 reads ADB_ENABLED as 0 even when USB debugging is on, so a 0 there can't tell
        // whether toggling wireless debugging restarts adbd. Keep the pin in that case: if the key
        // did change, the next TLS connection still refuses it as a changed certificate.
        val usbOff = usb == 0 && sdkInt < 37
        val mayRestart = before >= 0 && before != value && (setting == Settings.Global.ADB_ENABLED || usbOff)
        val observed = if (mayRestart) pins.snapshot() else null
        val written = write(context, setting, value.toLong())
        if (written && observed != null && Settings.Global.getInt(cr, setting, -1) == value) {
            pins.clearIfUnchanged(observed)
        }
        return written
    }
}

open class AdbServerPinException(
    message: String,
    val seenPin: String? = null,
    cause: Throwable? = null,
) : SSLException(message, cause)

class AdbServerCertChangedException(
    cause: Throwable? = null,
    seenPin: String? = null,
) : AdbServerPinException("adbd TLS certificate changed; confirm the key from the app", seenPin, cause)

class AdbServerPinMissingException(
    seenPin: String? = null,
) : AdbServerPinException("no key recorded for this boot yet; confirm the key from the app", seenPin)

/** Null boot counts retain an existing pin, rather than silently replacing it. */
class PreferenceAdbServerPinStore(
    private val preference: SharedPreferences,
    private val bootId: () -> String? = { null },
) {
    data class Snapshot(
        val pin: String?,
        val boot: String?,
        val generation: Long,
    )

    fun snapshot(hideWhenBootUnknown: Boolean = false): Snapshot =
        synchronized(lock) {
            val boot = bootId()
            val recordedBoot = preference.getString(CONNECT_BOOT_KEY, null)
            val pin = preference.getString(CONNECT_KEY, null)
            val valid =
                when {
                    pin == null -> false
                    boot == null || recordedBoot == null -> !hideWhenBootUnknown
                    boot != recordedBoot -> false
                    else -> true
                }
            Snapshot(
                if (valid) pin else null,
                boot,
                preference.getLong(GENERATION_KEY, 0),
            )
        }

    val connectPin: String? get() = snapshot(hideWhenBootUnknown = true).pin

    /** A parallel connection or a restart must not let an older handshake overwrite the pin. */
    fun commit(
        pin: String,
        observed: Snapshot,
    ) =
        synchronized(lock) {
            val now = snapshot()
            val concurrentSameFirstUse =
                observed.pin == null &&
                    now.pin == pin &&
                    now.generation == observed.generation + 1
            if (now.boot != observed.boot ||
                (now.generation != observed.generation && !concurrentSameFirstUse) ||
                (now.pin != observed.pin && now.pin != pin)
            ) {
                throw AdbServerCertChangedException()
            }
            val changed = now.pin != pin
            val edit = preference.edit().putString(CONNECT_KEY, pin)
            if (now.boot != null) {
                edit.putString(CONNECT_BOOT_KEY, now.boot)
            } else if (changed) {
                edit.remove(CONNECT_BOOT_KEY)
            }
            if (changed) edit.putLong(GENERATION_KEY, now.generation + 1)
            check(edit.commit()) { "could not store adbd TLS certificate pin" }
        }

    fun clearIfUnchanged(observed: Snapshot) {
        synchronized(lock) {
            if (snapshot() == observed) clear()
        }
    }

    fun clear() =
        synchronized(lock) {
            check(
                preference
                    .edit()
                    .remove(CONNECT_KEY)
                    .remove(CONNECT_BOOT_KEY)
                    .putLong(GENERATION_KEY, preference.getLong(GENERATION_KEY, 0) + 1)
                    .commit(),
            ) {
                "could not clear adbd TLS certificate pin"
            }
        }

    companion object {
        const val CONNECT_KEY = "adb_server_pin_connect"
        const val CONNECT_BOOT_KEY = "adb_server_pin_connect_boot"
        const val GENERATION_KEY = "adb_server_pin_generation"
        private val lock = Any()
    }
}

/** Checks the SPKI inside TLS, before the client certificate and CertificateVerify are sent. */
class PinnedAdbServerTrustManager(
    private val pins: PreferenceAdbServerPinStore,
    private val expectedPin: String? = null,
    private val log: ((String) -> Unit)? = null,
    private val requireRecordedPin: Boolean = false,
    private val requiredPin: String? = null,
) : X509ExtendedTrustManager() {
    private val observed = pins.snapshot()
    private var acceptedPin: String? = null
    var mismatchSeen = false
        private set

    /** The SHA-256 pin seen during the handshake, if any. */
    var seenPin: String? = null
        private set

    private fun check(chain: Array<out X509Certificate>?) {
        acceptedPin = null
        val leaf = chain?.firstOrNull() ?: throw CertificateException("adbd presented no certificate")
        val pin = AdbServerPin.of(leaf)
        seenPin = pin
        if ((requiredPin != null && pin != requiredPin) ||
            (expectedPin != null && pin != expectedPin) ||
            (observed.pin != null && observed.pin != pin && pin != expectedPin)
        ) {
            mismatchSeen = true
            throw CertificateException("adbd TLS certificate changed")
        }
        if (observed.pin == null && expectedPin == null && requireRecordedPin) {
            throw AdbServerPinMissingException(pin)
        }
        acceptedPin = pin
    }

    /** Only A_CNXN received over this TLS connection completes first use or an interactive change. */
    fun commitFirstUse() {
        val pin = acceptedPin ?: return
        pins.commit(pin, observed)
        if (observed.pin != pin) {
            val message = if (observed.pin == null) "pinned adbd TLS certificate on first connect" else "pinned changed adbd TLS certificate on interactive start"
            log?.invoke("$message\n")
        }
    }

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ) = check(chain)

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ) = check(chain)

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) = check(chain)

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ): Unit = throw CertificateException("client certificates are not accepted")

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ): Unit = throw CertificateException("client certificates are not accepted")

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ): Unit = throw CertificateException("client certificates are not accepted")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** Pairing uses SPAKE2 and a separate system_server certificate, not the connect-port pin. */
@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
object PairingAdbServerTrustManager : X509ExtendedTrustManager() {
    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ) {}

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ) {}

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) {}

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ) {}

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ) {}

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) {}

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
