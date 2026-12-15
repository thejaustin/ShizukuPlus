package af.shizuku.manager.plugin

import af.shizuku.telemetry.TelemetryPlugin
import android.content.Context
import dalvik.system.DexClassLoader
import timber.log.Timber
import java.io.File

/**
 * Android 14+ (API 34+) compliant dynamic DEX loader for verified `.spp` plugin bundles.
 *
 * Security invariants:
 * - Refuses to load any file outside the app-private `filesDir/plugins/` directory.
 * - Enforces `file.setReadOnly()` (`chmod 0444`) immediately prior to constructing [DexClassLoader]
 *   to satisfy Android 14+ Safer Dynamic Code Loading (DCL) and prevent TOCTOU tampering.
 */
object DexPluginLoader {
    fun loadTelemetryPlugin(
        context: Context,
        sppFile: File,
        entryClass: String,
    ): TelemetryPlugin? {
        val pluginsRoot = PluginManager.pluginsRootDir(context).canonicalFile
        val canonicalTarget = sppFile.canonicalFile
        if (!canonicalTarget.path.startsWith(pluginsRoot.path + File.separator)) {
            Timber.e("Refusing to load plugin outside private plugins directory: %s", canonicalTarget)
            return null
        }
        if (!canonicalTarget.isFile) {
            Timber.w("Plugin bundle missing: %s", canonicalTarget)
            return null
        }

        // CRITICAL for Android 14+ (API 34+): ART rejects writable DEX/JAR/APK files.
        if (canonicalTarget.canWrite() && !canonicalTarget.setReadOnly()) {
            Timber.e("Failed to mark plugin read-only before DexClassLoader: %s", canonicalTarget)
            return null
        }

        return try {
            val optimizedDir = File(context.codeCacheDir, "plugins_odex").apply { mkdirs() }
            val classLoader =
                DexClassLoader(
                    canonicalTarget.absolutePath,
                    optimizedDir.absolutePath,
                    null,
                    context.classLoader,
                )
            val clazz = classLoader.loadClass(entryClass)
            val instance = clazz.getDeclaredConstructor().newInstance()
            if (instance !is TelemetryPlugin) {
                Timber.e("Plugin class %s does not implement TelemetryPlugin", entryClass)
                return null
            }
            instance
        } catch (t: Throwable) {
            Timber.e(t, "Failed to load DEX telemetry plugin %s from %s", entryClass, canonicalTarget)
            null
        }
    }
}
