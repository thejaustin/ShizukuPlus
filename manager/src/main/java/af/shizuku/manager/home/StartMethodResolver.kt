package af.shizuku.manager.home

/**
 * Pure, unit-testable resolver for the human-readable Shizuku active transport label shown on
 * the Home status card (`Root`, `Wireless ADB (port)`, `ADB over TCP (port)`, `ADB (USB)`,
 * `Device Owner`, or `ADB`).
 */
object StartMethodResolver {
    fun resolve(
        uid: Int,
        recordedTransport: String,
        recordedPort: Int,
        liveTlsPort: String,
        liveTcpPort: String,
        liveUsbState: String,
    ): String {
        if (uid == 0) return "Root"
        if (uid != 2000) return "ADB"

        val tls = normalizePort(liveTlsPort)
        val tcp = normalizePort(liveTcpPort)
        val usbActive = liveUsbState.contains("adb", ignoreCase = true)

        // If USB ADB is actively connected and neither TLS nor TCP port is live, prefer USB
        // over a stale recorded wireless/TCP transport from an earlier session.
        if (usbActive && tls.isEmpty() && tcp.isEmpty() && recordedTransport != "adb_tcp") {
            return "ADB (USB)"
        }

        return when (recordedTransport) {
            "wireless_adb" -> {
                val port = tls.ifEmpty { if (recordedPort > 0) recordedPort.toString() else "" }
                if (port.isNotEmpty()) "Wireless ADB ($port)" else "Wireless ADB"
            }
            "adb_tcp" -> {
                val port = tcp.ifEmpty { if (recordedPort > 0) recordedPort.toString() else "" }
                if (port.isNotEmpty()) "ADB over TCP ($port)" else "ADB over TCP"
            }
            "adb_usb" -> "ADB (USB)"
            "device_owner" -> "Device Owner"
            else ->
                when {
                    tls.isNotEmpty() -> "Wireless ADB ($tls)"
                    tcp.isNotEmpty() -> "ADB over TCP ($tcp)"
                    usbActive -> "ADB (USB)"
                    else -> "ADB"
                }
        }
    }

    private fun normalizePort(raw: String): String {
        val trimmed = raw.trim()
        val num = trimmed.toIntOrNull() ?: return ""
        return if (num in 1..65535) num.toString() else ""
    }
}
