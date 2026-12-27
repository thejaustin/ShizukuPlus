package af.shizuku.manager.plugin

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipFile

/**
 * An add-on in one file, for installing without the release download: a ZIP with [MANIFEST_ENTRY]
 * (the same signed plugins.json a release has) and [BUNDLE_ENTRY] (the .spp it describes). Made by
 * `tools/plugin-sign/sign_plugin.py package`. Nothing in it is trusted until
 * [PluginManager.installPackage] has checked the signature.
 */
object AddOnPackage {
    const val MANIFEST_ENTRY = "plugins.json"
    const val BUNDLE_ENTRY = "plugin.spp"
    private const val MAX_MANIFEST_BYTES = 256L * 1024L

    /** Reads the description and writes the bundle to [bundleOut]. Null when it isn't an add-on file. */
    fun read(
        file: File,
        bundleOut: File,
        maxBundleBytes: Long,
    ): PluginDescriptor? =
        try {
            ZipFile(file).use { zip ->
                val manifest = zip.getEntry(MANIFEST_ENTRY)
                val bundle = zip.getEntry(BUNDLE_ENTRY)
                if (manifest == null || bundle == null) return null
                val json =
                    java.io.ByteArrayOutputStream().also { out ->
                        zip.getInputStream(manifest).use { copyCapped(it, out, MAX_MANIFEST_BYTES) }
                    }
                val descriptor =
                    PluginManifestParser
                        .parseRepositoryManifest(json.toString("UTF-8"), "")
                        .singleOrNull() ?: return null
                zip.getInputStream(bundle).use { input ->
                    bundleOut.outputStream().use { copyCapped(input, it, maxBundleBytes) }
                }
                descriptor
            }
        } catch (_: java.util.zip.ZipException) {
            null
        } catch (_: org.json.JSONException) {
            null
        }

    /** Sizes written in a ZIP can lie, so the limit applies to what is really read. */
    fun copyCapped(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long,
    ) {
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read < 0) return
            total += read
            if (total > maxBytes) throw java.io.IOException("Larger than ${maxBytes / 1024} KB")
            output.write(buf, 0, read)
        }
    }
}
