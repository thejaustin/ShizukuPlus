package af.shizuku.manager.update

import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/**
 * SHA-256 check of a downloaded update APK against the `SHA256SUMS` asset that CI publishes
 * next to it in the same GitHub release. Older releases use the digest GitHub records on the asset.
 * Fails closed: a missing, unreachable, malformed or
 * non-matching digest means the APK is not installed.
 *
 * This guards against a corrupted or truncated download and against a CDN/mirror serving bytes
 * that differ from what the release published. It shares the GitHub release as its trust root,
 * so it does NOT protect against someone who can edit release assets. Authenticity rests on
 * Android's same-signer rule for updates, which is why the updater never falls back to
 * uninstalling and reinstalling.
 */
object UpdateVerifier {
    private const val TAG = "UpdateVerifier"
    private const val RELEASE_DOWNLOAD_PREFIX = "${ReleaseUrls.PAGE}/download/"
    private const val CHECKSUMS_ASSET = "SHA256SUMS"
    private const val MAX_CHECKSUMS_BYTES = 64 * 1024
    private const val MAX_RELEASE_METADATA_BYTES = 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 8_000
    private val SAFE_SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]*$")
    private val DIGEST_LINE = Regex("^([0-9a-fA-F]{64}) [ *](.+?)\\s*$")

    /** The `SHA256SUMS` URL in the same release as [downloadUrl], or null if it is not a release asset URL over HTTPS. */
    fun checksumsUrlFor(downloadUrl: String): String? {
        if (!downloadUrl.startsWith(RELEASE_DOWNLOAD_PREFIX)) return null
        // Exactly "<tag>/<asset>"; anything else (extra segments, query, fragment, traversal) is rejected.
        val parts = downloadUrl.removePrefix(RELEASE_DOWNLOAD_PREFIX).split('/')
        if (parts.size != 2 || !SAFE_SEGMENT.matches(parts[0])) return null
        // GitHub percent-encodes the plus sign in official APK asset URLs.
        if (!SAFE_SEGMENT.matches(parts[1].replace("%2B", "+", ignoreCase = true))) return null
        return RELEASE_DOWNLOAD_PREFIX + parts[0] + "/" + CHECKSUMS_ASSET
    }

    /** Match both the selected release tag and filename before starting the download. */
    internal fun isExpectedAsset(
        downloadUrl: String,
        tag: String,
        fileName: String?,
    ): Boolean =
        fileName != null && checksumsUrlFor(downloadUrl) == "${RELEASE_DOWNLOAD_PREFIX}$tag/$CHECKSUMS_ASSET" && assetNameOf(downloadUrl) == fileName

    /** The asset file name of [downloadUrl], percent-decoded (matches the name in SHA256SUMS). */
    fun assetNameOf(downloadUrl: String): String? =
        try {
            URI(downloadUrl).path.substringAfterLast('/').takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }

    /** Finds [fileName]'s digest in `sha256sum` output ("<64 hex>  <name>" or "<64 hex> *<name>"). */
    fun parseDigest(
        sums: String,
        fileName: String,
    ): String? {
        val matches =
            sums
                .lineSequence()
                .mapNotNull { line -> DIGEST_LINE.find(line) }
                .filter { it.groupValues[2] == fileName }
                .map { it.groupValues[1].lowercase() }
                .toSet()
        // Conflicting entries for one name are treated as no usable digest.
        return matches.singleOrNull()
    }

    /** For releases predating SHA256SUMS, use GitHub's own digest for this exact asset and tag. */
    internal fun releaseDigest(
        release: JSONObject,
        downloadUrl: String,
    ): String? {
        val sumsUrl = checksumsUrlFor(downloadUrl) ?: return null
        if (release.optString("tag_name") != sumsUrl.removePrefix(RELEASE_DOWNLOAD_PREFIX).substringBefore('/')) return null
        val name = assetNameOf(downloadUrl) ?: return null
        val assets = release.optJSONArray("assets") ?: return null
        val matching = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.singleOrNull { it.optString("name") == name } ?: return null
        if (matching.optString("browser_download_url") != downloadUrl) return null
        val digest = matching.optString("digest")
        return Regex("sha256:([a-fA-F0-9]{64})")
            .matchEntire(digest)
            ?.groupValues
            ?.get(1)
            ?.lowercase()
    }

    /**
     * Fetches the published digest for [downloadUrl]'s asset, hashes [downloaded] while copying
     * it to [staged], and returns [staged] only if the digests match. [staged] must be in
     * app-private storage: [downloaded] sits in external storage that other apps may be able to
     * write to, so the installer must use the copy whose bytes were the ones hashed (no
     * check-then-use gap). Blocking; call from an IO dispatcher. [staged] is deleted on failure.
     */
    fun verifyAndStage(
        downloaded: File,
        downloadUrl: String,
        staged: File,
    ): File? {
        var verified = false
        try {
            val checksumsUrl = checksumsUrlFor(downloadUrl) ?: return reject("not a release asset URL: $downloadUrl")
            val name = assetNameOf(downloadUrl) ?: return reject("no asset name in $downloadUrl")
            val expected =
                try {
                    val sums = fetchText(checksumsUrl, MAX_CHECKSUMS_BYTES) ?: return reject("could not read $CHECKSUMS_ASSET")
                    parseDigest(sums, name)
                } catch (_: FileNotFoundException) {
                    val tag = checksumsUrl.removePrefix(RELEASE_DOWNLOAD_PREFIX).substringBefore('/')
                    val metadata = fetchText("${ReleaseUrls.API}/tags/$tag", MAX_RELEASE_METADATA_BYTES)
                    metadata?.let { releaseDigest(JSONObject(it), downloadUrl) }
                } ?: return reject("no unique SHA-256 digest for $name")

            val md = MessageDigest.getInstance("SHA-256")
            downloaded.inputStream().use { input ->
                staged.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n)
                        output.write(buf, 0, n)
                    }
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            if (actual != expected) {
                return reject("digest mismatch for $name (expected $expected, got $actual)")
            }
            Timber.tag(TAG).i("SHA-256 verified for $name")
            verified = true
            return staged
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Update verification failed")
            return null
        } finally {
            if (!verified) staged.delete()
        }
    }

    private fun reject(reason: String): File? {
        Timber.tag(TAG).w("Refusing update: $reason")
        return null
    }

    private fun fetchText(
        urlString: String,
        maxBytes: Int,
    ): String? {
        val connection =
            (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Shizuku+")
            }
        try {
            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_NOT_FOUND) throw FileNotFoundException(urlString)
            if (status != HttpURLConnection.HTTP_OK) return null
            // HttpURLConnection never follows an https -> http redirect, but check the final URL anyway.
            if (connection.url.protocol != "https") return null
            val out = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buf = ByteArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) return null
                }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            connection.disconnect()
        }
    }
}
