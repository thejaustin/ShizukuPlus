package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import af.shizuku.manager.settings.SettingsActivity
import af.shizuku.manager.utils.CustomTabsHelper
import android.view.View
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Fills dialog_update_summary.xml: version path, how much changed, and the digest of what it was. */
class UpdateSummaryBinder(
    private val root: View,
) {
    private val ctx = root.context
    private val headline = root.findViewById<TextView>(R.id.headline)
    private val subtitle = root.findViewById<TextView>(R.id.subtitle)
    private val progress = root.findViewById<View>(R.id.progress)
    private val message = root.findViewById<TextView>(R.id.message)
    private val digestView = root.findViewById<ChangeDigestView>(R.id.digest)
    private val state = ChangeDigestView.State()

    /** Shown above the changes for as long as the dialog is open, e.g. why there is no download button. */
    var note: CharSequence? = null
        set(value) {
            field = value
            message.text = value
            message.visibility = if (value == null) View.GONE else View.VISIBLE
        }

    fun setLoading(loading: Boolean) {
        progress.visibility = if (loading) View.VISIBLE else View.GONE
    }

    /** The version path alone, for when there are no notes to show (yet). */
    fun bindVersions(
        from: String?,
        to: String,
    ) {
        ChangeRows.bindVersionPath(root, from?.removePrefix("v"), to.removePrefix("v"))
        headline.visibility = View.GONE
        subtitle.visibility = View.GONE
    }

    fun showMessage(text: Int) {
        if (note == null) message.setText(text)
        message.visibility = View.VISIBLE
        digestView.visibility = View.GONE
    }

    /**
     * @param releases newest first; the ones marked new are summed up, or the installed one if none are
     * @param from the version before them, or null to use the release right below the new ones
     * @return false when there was nothing to show
     */
    suspend fun bind(
        releases: List<ReleaseItem>,
        from: String? = null,
    ): Boolean {
        if (releases.isEmpty()) return false
        val (pool, digest) =
            withContext(Dispatchers.Default) {
                // Older releases are only there for browsing; reading them too would be wasted work.
                val wanted = releases.filter { it.isNew }.ifEmpty { releases }
                val pool = ReleaseDigest.pool(wanted.map { TimelineRelease.from(it) })
                pool to ReleaseDigest.of(pool)
            }
        val newest = pool.first()
        val before = releases.indexOfLast { it.isNew }.takeIf { it >= 0 }?.let { releases.getOrNull(it + 1)?.tag }
        bindVersions(from ?: before, newest.tag)

        if (newest.isNew) {
            headline.text = ctx.resources.getQuantityString(R.plurals.changelog_new_releases, pool.size, pool.size)
            headline.visibility = View.VISIBLE
        }
        val changes = ctx.resources.getQuantityString(R.plurals.changelog_change_count, digest.changeCount, digest.changeCount)
        val date = ChangelogTimelineAdapter.relativeDate(newest.date)
        val prerelease = if (newest.isPrerelease) ctx.getString(R.string.changelog_badge_prerelease) else null
        subtitle.text = listOfNotNull(changes, date, prerelease).joinToString(" · ")
        subtitle.visibility = View.VISIBLE
        message.visibility = if (note == null) View.GONE else View.VISIBLE
        digestView.visibility = View.VISIBLE
        digestView.bind(
            digest,
            state,
            onColoredCard = false,
            onLink = { url -> runCatching { CustomTabsHelper.launchUrlOrCopy(ctx, url) } },
            onTry = { key -> SettingsActivity.openAt(ctx, key, backToCaller = true) },
        )
        return true
    }
}
