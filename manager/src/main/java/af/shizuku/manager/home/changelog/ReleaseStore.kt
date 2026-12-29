package af.shizuku.manager.home.changelog

import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import af.shizuku.manager.update.UpdateChecker
import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import kotlin.concurrent.thread

/**
 * Holds the releases the What's New dialogs show. Months of release notes are too big for fragment
 * arguments (saved state over about 1 MB crashes the app), so they stay in memory, with a cache
 * file to read back if the process is killed while a dialog is open.
 */
object ReleaseStore {
    private const val FILE_NAME = "whats_new_releases.json"

    @Volatile
    private var current: List<ReleaseItem>? = null

    fun put(
        context: Context,
        releases: List<UpdateChecker.ReleaseEntry>,
    ) {
        val items = releases.map { ReleaseItem(it.tagName, it.publishedAt, it.body, it.isNew, it.isPrerelease) }
        current = items
        val file = AtomicFile(File(context.cacheDir, FILE_NAME))
        thread(name = "whats-new-cache") {
            synchronized(this) {
                val out = runCatching { file.startWrite() }.getOrNull() ?: return@synchronized
                try {
                    out.write(encode(items).toByteArray())
                    file.finishWrite(out)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to cache release notes")
                    file.failWrite(out)
                }
            }
        }
    }

    fun get(context: Context): List<ReleaseItem> =
        current ?: runCatching {
            decode(String(AtomicFile(File(context.cacheDir, FILE_NAME)).readFully()))
        }.getOrDefault(emptyList()).also { current = it }

    private fun encode(items: List<ReleaseItem>): String =
        JSONArray()
            .apply {
                items.forEach {
                    put(
                        JSONObject()
                            .put("tag", it.tag)
                            .put("date", it.date)
                            .put("body", it.body)
                            .put("is_new", it.isNew)
                            .put("is_prerelease", it.isPrerelease),
                    )
                }
            }.toString()

    private fun decode(json: String): List<ReleaseItem> {
        val arr = JSONArray(json)
        return (0 until arr.length())
            .map { i ->
                val obj = arr.getJSONObject(i)
                ReleaseItem(
                    tag = obj.optString("tag", ""),
                    date = obj.optString("date", ""),
                    body = obj.optString("body", ""),
                    isNew = obj.optBoolean("is_new", false),
                    isPrerelease = obj.optBoolean("is_prerelease", false),
                )
            }.filter { it.tag.isNotBlank() }
    }
}
