package af.shizuku.manager.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Supported plugin runtimes in ShizukuPlus:
 * - [DEX]: Signed `.spp` bytecode bundle loaded via `DexClassLoader` from read-only app-private
 *   storage (Morphe/CloudStream pattern) — primary runtime for official SDK-heavy plugins like Sentry.
 * - [JS]: Sandboxed `.sjs` JavaScript plugin loaded from URL manifest (Grayjay pattern) — secondary
 *   runtime for lightweight community plugins that don't need full Android DEX access.
 */
enum class PluginRuntime(
    val wireValue: String,
) {
    DEX("dex"),
    JS("js"),
    ;

    companion object {
        /** Returns null for unknown runtimes; callers must reject them rather than guess. */
        fun fromWire(value: String?): PluginRuntime? =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) }
    }
}

enum class PluginTrustTier(
    val wireValue: String,
) {
    OFFICIAL("official"),
    COMMUNITY("community"),
    ;

    companion object {
        fun fromWire(value: String?): PluginTrustTier =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: COMMUNITY
    }
}

enum class PluginInstallState {
    NOT_INSTALLED,
    INSTALLED_DISABLED,
    ACTIVE,
    QUOTA_REACHED,
    LOAD_FAILED,
}

data class PluginDescriptor(
    val id: String,
    val name: String,
    val summary: String,
    val version: String,
    val versionCode: Int,
    val minAppVersionCode: Int,
    val runtime: PluginRuntime,
    val trustTier: PluginTrustTier,
    val artifactUrl: String,
    val sha256: String,
    val signature: String,
    val sizeBytes: Long,
    val permissions: List<String>,
    val entryClass: String,
    val repoUrl: String,
)

data class InstalledPluginRecord(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val runtime: PluginRuntime,
    val trustTier: PluginTrustTier,
    val entryClass: String,
    val sha256: String,
    val signature: String,
    val minAppVersionCode: Int,
    val permissions: List<String>,
    val filePath: String,
    val installedAt: Long,
)

object PluginManifestParser {
    fun parseRepositoryManifest(
        json: String,
        repoUrl: String,
    ): List<PluginDescriptor> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("plugins") ?: return emptyList()
        val list = ArrayList<PluginDescriptor>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val artifactUrl = obj.optString("artifactUrl").trim()
            if (id.isEmpty() || artifactUrl.isEmpty()) continue
            // Unknown plugin types are rejected, never defaulted to a runtime.
            val runtime = PluginRuntime.fromWire(obj.optString("runtime", "dex")) ?: continue
            list.add(
                PluginDescriptor(
                    id = id,
                    name = obj.optString("name", id),
                    summary = obj.optString("summary", ""),
                    version = obj.optString("version", "1.0.0"),
                    versionCode = obj.optInt("versionCode", 1),
                    minAppVersionCode = obj.optInt("minAppVersionCode", 0),
                    runtime = runtime,
                    trustTier = PluginTrustTier.fromWire(obj.optString("trustTier", "community")),
                    artifactUrl = artifactUrl,
                    sha256 = obj.optString("sha256", "").trim(),
                    signature = obj.optString("signature", "").trim(),
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    permissions = parseStringList(obj.optJSONArray("permissions")),
                    entryClass = obj.optString("entryClass", "").trim(),
                    repoUrl = repoUrl,
                ),
            )
        }
        return list
    }

    fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }
}
