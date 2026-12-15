package af.shizuku.manager.fleet

import af.shizuku.manager.ShizukuSettings
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Applies a JSON fleet profile to Shizuku's preferences. Keys map 1:1 onto
 * [ShizukuSettings.Keys]; the few that have side effects (start-on-boot, watchdog, TCP mode,
 * update settings) go through their setters so component state stays consistent. The complete profile
 * is checked before applying side effects. Runtime failures are reported per key.
 */
object FleetProfileApplier {
    private const val MAX_PROFILE_BYTES = 64 * 1024

    private val knownKeys =
        setOf(
            "mode",
            "start_on_boot",
            "watchdog",
            "tcp_mode",
            "tcp_port",
            "auto_disable_usb_debugging",
            "legacy_pairing",
            "update_mode",
        )

    data class Result(
        val success: Boolean,
        val appliedCount: Int,
        val skippedCount: Int,
        val errors: List<String>,
        val message: String,
        /** Hex SHA-256 of the profile bytes as read; null when they were never read. */
        val profileSha256: String? = null,
    )

    @JvmStatic
    fun applyJson(
        context: Context,
        json: String,
    ): Result {
        if (!FleetAccess.isEnabled(context)) return Result(false, 0, 0, emptyList(), "Fleet administration is disabled")
        return try {
            val profile = JSONObject(json)
            applyProfile(context, profile)
        } catch (e: Exception) {
            // org.json appends the whole input to its syntax errors; never echo file contents.
            Result(false, 0, 0, listOf("Invalid JSON"), "Profile parse failed: invalid JSON")
        }
    }

    // Older Android versions expose external app storage to other apps with storage access.
    private fun allowedDirs(context: Context): List<File> =
        listOfNotNull(
            context.filesDir.resolve("fleet"),
            if (android.os.Build.VERSION.SDK_INT >= 30) context.getExternalFilesDir(null) else null,
        ).map { it.canonicalFile }

    private fun isAllowedPath(
        context: Context,
        file: File,
    ): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return allowedDirs(context).any { dir ->
            canonical.path == dir.path || canonical.path.startsWith(dir.path + File.separator)
        }
    }

    @JvmStatic
    fun applyFromPath(
        context: Context,
        path: String,
    ): Result {
        val file = File(path)
        if (!isAllowedPath(context, file)) {
            val where = allowedDirs(context).joinToString(" or ") { it.path }
            return Result(false, 0, 0, listOf("Path not allowed"), "Profile must be under $where")
        }
        return try {
            file.inputStream().use { applyStream(context, it) }
        } catch (e: Exception) {
            Result(false, 0, 0, listOf(e.javaClass.simpleName), "Failed to read profile: ${e.javaClass.simpleName}")
        }
    }

    @JvmStatic
    fun applyFromUri(
        context: Context,
        uri: Uri,
    ): Result {
        when (uri.scheme) {
            "file" -> return applyFromPath(context, uri.path ?: "")
            "content" -> {
                // Never let a caller read the manager's own providers back through this activity.
                // Resolve the authority (minus any "<userId>@" prefix) to its owning package rather
                // than string-matching, since this app also owns authorities under other names.
                val authority = (uri.authority ?: "").replace(Regex("^\\d+@"), "")
                val owner =
                    runCatching {
                        context.packageManager.resolveContentProvider(authority, 0)?.packageName
                    }.getOrNull()
                if (authority.isEmpty() || owner == null || owner == context.packageName) {
                    return Result(false, 0, 0, listOf("URI not allowed"), "Profile URI must point at another app's provider")
                }
            }
            else -> return Result(false, 0, 0, listOf("Unsupported URI scheme"), "Unsupported URI scheme")
        }
        return try {
            val stream =
                context.contentResolver.openInputStream(uri)
                    ?: return Result(false, 0, 0, listOf("Cannot open URI"), "Cannot open profile URI")
            stream.use { applyStream(context, it) }
        } catch (e: Exception) {
            Result(false, 0, 0, listOf(e.javaClass.simpleName), "Failed to read profile URI: ${e.javaClass.simpleName}")
        }
    }

    private fun applyStream(
        context: Context,
        stream: InputStream,
    ): Result {
        val buffer = ByteArray(4096)
        val output = ByteArrayOutputStream()
        while (true) {
            val size = stream.read(buffer)
            if (size < 0) break
            if (output.size() + size > MAX_PROFILE_BYTES) {
                return Result(false, 0, 0, listOf("Profile too large"), "Profile exceeds 64 KiB")
            }
            output.write(buffer, 0, size)
        }
        val bytes = output.toByteArray()
        return applyJson(context, String(bytes, Charsets.UTF_8)).copy(profileSha256 = FleetApplyReport.sha256Hex(bytes))
    }

    private fun applyProfile(
        context: Context,
        profile: JSONObject,
    ): Result {
        val errors = mutableListOf<String>()
        val prefs = ShizukuSettings.getPreferences()
        val meta = profile.optJSONObject("_meta")
        if (profile.has("_meta") && meta == null || meta?.has("clear_existing") == true && meta.opt("clear_existing") !is Boolean) {
            return Result(false, 0, 1, listOf("Invalid metadata"), "Invalid fleet profile")
        }
        val clearExisting = meta?.optBoolean("clear_existing", false) ?: false

        // Validate the complete request before a reset, preference edit or component change.
        for (key in profile.keys()) {
            if (key.startsWith("_")) continue
            val value = profile.get(key)
            val valid =
                runCatching {
                    when (key) {
                        "mode" -> parseLaunchMode(value) in ShizukuSettings.LaunchMethod.UNKNOWN..ShizukuSettings.LaunchMethod.ADB
                        "tcp_port" -> parseTcpPort(value).isNotEmpty()
                        "update_mode" -> parseUpdateMode(value) in setOf("off", "stable", "beta", "dev")
                        else -> key in knownKeys && value is Boolean
                    }
                }.getOrDefault(false)
            if (!valid) return Result(false, 0, 1, listOf("Invalid profile key or value"), "Invalid fleet profile")
        }

        var applied = 0
        var skipped = 0

        // clear_existing resets only the keys a profile can set, never the auth token or the
        // operator's other hardening toggles, and is committed before the setters below run so
        // their own apply()s are not wiped by a later batch clear.
        if (clearExisting) {
            val reset = prefs.edit()
            knownKeys.forEach { reset.remove(it) }
            // update_mode is a profile-level alias for these two stored keys.
            reset.remove(ShizukuSettings.Keys.KEY_AUTO_UPDATE_ENABLED)
            reset.remove(ShizukuSettings.Keys.KEY_UPDATE_CHANNEL)
            if (!reset.commit()) return Result(false, 0, 0, listOf("Settings write failed"), "Could not reset fleet preferences")
            // Removing a preference does not change PackageManager component overrides, stop
            // a service or cancel its alarm. Use the normal setters for omitted runtime controls.
            try {
                if (!profile.has("start_on_boot")) ShizukuSettings.setStartOnBoot(context, true) // Manifest default.
                if (!profile.has("watchdog")) ShizukuSettings.setWatchdog(context, ShizukuSettings.getWatchdog())
            } catch (e: RuntimeException) {
                return Result(false, 0, 0, listOf(e.javaClass.simpleName), "Could not reset fleet services")
            }
        }
        val editor = prefs.edit()

        val keys = profile.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.startsWith("_")) continue
            try {
                when (key) {
                    "mode" -> editor.putInt(key, parseLaunchMode(profile.get(key)))
                    "tcp_port" -> editor.putString(key, parseTcpPort(profile.get(key)))
                    "tcp_mode" -> ShizukuSettings.setTcpMode(profile.getBoolean(key))
                    "start_on_boot" -> ShizukuSettings.setStartOnBoot(context, profile.getBoolean(key))
                    "watchdog" -> ShizukuSettings.setWatchdog(context, profile.getBoolean(key))
                    "update_mode" -> applyUpdateMode(profile.get(key))
                    else -> editor.putBoolean(key, profile.getBoolean(key))
                }
                applied++
            } catch (e: Exception) {
                skipped++
                errors.add("$key: ${e.message}")
            }
        }

        editor.apply()

        val message =
            "Applied $applied preferences, skipped $skipped" +
                if (errors.isEmpty()) "" else " (${errors.size} errors)"

        return Result(errors.isEmpty(), applied, skipped, errors, message)
    }

    private fun parseLaunchMode(value: Any): Int =
        when (value) {
            is Int -> value
            is String ->
                when (value.lowercase()) {
                    "unknown", "none" -> ShizukuSettings.LaunchMethod.UNKNOWN
                    "root" -> ShizukuSettings.LaunchMethod.ROOT
                    "adb" -> ShizukuSettings.LaunchMethod.ADB
                    else -> throw IllegalArgumentException("Unknown launch mode: $value")
                }
            else -> throw IllegalArgumentException("Unsupported type for mode: ${value.javaClass.simpleName}")
        }

    /**
     * The old fork stored a single update_mode int (0 off / 1 stable / 2 beta); this base keeps an
     * enable flag plus a channel ("stable" or "dev"). Accept both spellings.
     */
    private fun parseUpdateMode(value: Any): String =
        when (value) {
            is Int ->
                when (value) {
                    0 -> "off"
                    1 -> "stable"
                    2 -> "beta"
                    else -> throw IllegalArgumentException("Unknown update mode: $value")
                }
            is String -> value.lowercase()
            else -> throw IllegalArgumentException("Unsupported type for update_mode: ${value.javaClass.simpleName}")
        }

    private fun applyUpdateMode(value: Any) {
        when (parseUpdateMode(value)) {
            "off" -> ShizukuSettings.setAutoUpdateEnabled(false)
            "stable" -> {
                ShizukuSettings.setAutoUpdateEnabled(true)
                ShizukuSettings.setUpdateChannel("stable")
            }
            "beta", "dev" -> {
                ShizukuSettings.setAutoUpdateEnabled(true)
                ShizukuSettings.setUpdateChannel("dev")
            }
            else -> throw IllegalArgumentException("Unknown update mode: $value")
        }
    }

    private fun parseTcpPort(value: Any): String {
        val port =
            when (value) {
                is Int -> value
                is String ->
                    value.trim().toIntOrNull()
                        ?: throw IllegalArgumentException("tcp_port is not a number: $value")
                else -> throw IllegalArgumentException("Unsupported type for tcp_port: ${value.javaClass.simpleName}")
            }
        require(port in 1..65535) { "tcp_port out of range: $port" }
        return port.toString()
    }
}
