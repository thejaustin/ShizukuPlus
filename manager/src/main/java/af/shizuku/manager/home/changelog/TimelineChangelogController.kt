package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import af.shizuku.manager.settings.SettingsActivity
import af.shizuku.manager.update.UpdateChecker
import af.shizuku.manager.utils.CustomTabsHelper
import af.shizuku.manager.utils.HapticUtils
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drives the "Timeline" changelog style: parses releases into categorised sections, shows them on
 * a rail, lets the user filter by change kind and sort, and pages in older releases on demand.
 * The design is inspired by Morphe Manager's timeline changelog (no code reused).
 */
class TimelineChangelogController(
    private val fragment: Fragment,
    private val root: View,
    private val initial: List<ReleaseItem>,
) {
    private val ctx = root.context

    private val installedTag = TimelineRelease.installedTag
    private val releases = mutableListOf<TimelineRelease>()
    private val selectedKinds = mutableSetOf<ChangeKind>()
    private var sort = ChangelogSort.NEWEST

    // The first page that can hold a release older than the initial set.
    private var nextPage = initial.size / PAGE_SIZE + 1
    private var olderState = OlderState.IDLE
    private var exhausted = initial.size < MIN_FOR_MORE

    private enum class OlderState { IDLE, LOADING, FAILED }

    private val adapter =
        ChangelogTimelineAdapter(
            onLink = { url -> runCatching { CustomTabsHelper.launchUrlOrCopy(ctx, url) } },
            onRetryOlder = { loadOlder() },
            onTry = { key -> SettingsActivity.openAt(ctx, key, backToCaller = true) },
        )
    private val list = root.findViewById<RecyclerView>(R.id.timeline_list)
    private val empty = root.findViewById<TextView>(R.id.empty_text)
    private val filterGroup = root.findViewById<ChipGroup>(R.id.filter_chips)
    private val sortChip = root.findViewById<Chip>(R.id.sort_chip)

    val selectedTag: String get() = releases.firstOrNull()?.tag ?: ""

    fun setup() {
        val lm = LinearLayoutManager(ctx)
        list.layoutManager = lm
        list.adapter = adapter
        list.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(
                    rv: RecyclerView,
                    dx: Int,
                    dy: Int,
                ) {
                    if (dy > 0 && lm.findLastVisibleItemPosition() >= adapter.itemCount - 3) loadOlder()
                }
            },
        )
        (filterGroup.parent as? View)?.visibility = View.GONE
        sortChip.setOnClickListener { showSortMenu() }
        updateSortLabel()
        // A long gap means a hundred release bodies to read, too slow for the main thread.
        adapter.submit(listOf(TimelineRow.Loading), openSections = false)
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            releases.addAll(withContext(Dispatchers.Default) { initial.map { TimelineRelease.from(it) } })
            buildFilters()
            render()
        }
    }

    private fun buildFilters() {
        filterGroup.removeAllViews()
        val present = ChangeKind.values().filter { k -> releases.any { it.count(k) > 0 } }
        if (present.size < 2) {
            (filterGroup.parent as? View)?.visibility = View.GONE
            return
        }
        (filterGroup.parent as? View)?.visibility = View.VISIBLE
        val all =
            Chip(ctx).apply {
                setText(R.string.changelog_filter_all)
                isCheckable = true
                isChecked = selectedKinds.isEmpty()
                setOnClickListener {
                    HapticUtils.segmentTick(this)
                    selectedKinds.clear()
                    buildFilters()
                    render()
                }
            }
        filterGroup.addView(all)
        present.forEach { kind ->
            filterGroup.addView(
                Chip(ctx).apply {
                    setText(kind.label)
                    isCheckable = true
                    isChecked = kind in selectedKinds
                    if (kind.icon != 0) {
                        chipIcon =
                            androidx.core.content.ContextCompat
                                .getDrawable(ctx, kind.icon)
                        isChipIconVisible = true
                    }
                    setOnClickListener {
                        HapticUtils.segmentTick(this)
                        if (!selectedKinds.remove(kind)) selectedKinds.add(kind)
                        all.isChecked = selectedKinds.isEmpty()
                        render()
                    }
                },
            )
        }
    }

    private fun showSortMenu() {
        HapticUtils.tap(sortChip)
        PopupMenu(ctx, sortChip)
            .apply {
                ChangelogSort.values().forEachIndexed { i, s ->
                    menu.add(0, i, i, s.label).isChecked = s == sort
                }
                menu.setGroupCheckable(0, true, true)
                menu.add(1, EXPAND_ALL_ID, 100, if (adapter.allExpanded) R.string.changelog_collapse_all else R.string.changelog_expand_all)
                setOnMenuItemClickListener {
                    if (it.itemId == EXPAND_ALL_ID) {
                        HapticUtils.segmentTick(sortChip)
                        adapter.setAllExpanded(!adapter.allExpanded)
                        return@setOnMenuItemClickListener true
                    }
                    sort = ChangelogSort.values()[it.itemId]
                    HapticUtils.segmentTick(sortChip)
                    updateSortLabel()
                    render()
                    true
                }
            }.show()
    }

    private fun updateSortLabel() = sortChip.setText(sort.label)

    private fun render() {
        val latestTag = releases.firstOrNull()?.tag
        // With updates in between, mark where the user's previous version sits so the new
        // releases above it read as "what you missed".
        val leftOffTag = leftOff()?.tag
        val filtered =
            sort
                .apply(releases.map { it.copy(isLatest = it.tag == latestTag, isLeftOff = it.tag == leftOffTag) })
                .mapNotNull { r ->
                    if (r.sections.isEmpty() && !r.isInstalled) {
                        // Nothing user-facing left (e.g. a README-only pre-release).
                        null
                    } else if (selectedKinds.isEmpty()) {
                        r
                    } else {
                        r
                            .copy(
                                sections =
                                    r.sections.mapNotNull { s ->
                                        // A security fix shows under Fixes and under Security, whichever is picked.
                                        val items = s.items.filter { c -> c.kinds.any { it in selectedKinds } }
                                        s.copy(items = items).takeIf { items.isNotEmpty() }
                                    },
                            ).takeIf { it.sections.isNotEmpty() }
                    }
                }

        val rows = mutableListOf<TimelineRow>()
        val summary = summaryRow()?.also { rows.add(it) }
        // A summary of one release already holds all its changes; don't list that release again. The
        // line then starts at the summary card, which stands for that release.
        val summed = summary?.takeIf { it.digest.releaseCount == 1 && selectedKinds.isEmpty() }?.toLabel
        val listed = filtered.filter { it.tag.removePrefix("v") != summed }
        val showFooter = olderState != OlderState.IDLE
        rows.addAll(
            ChangelogTimelineAdapter.releaseRows(
                listed,
                lineStartsAbove = summed != null,
                lineGoesOn = showFooter,
                showMonths = sort != ChangelogSort.MOST_CHANGES,
            ),
        )
        when (olderState) {
            OlderState.LOADING -> rows.add(TimelineRow.Loading)
            OlderState.FAILED -> rows.add(TimelineRow.Failed)
            OlderState.IDLE -> Unit
        }
        empty.visibility = if (filtered.isEmpty() && olderState == OlderState.IDLE) View.VISIBLE else View.GONE
        list.visibility = if (empty.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        adapter.submit(rows, openSections = selectedKinds.isNotEmpty())
    }

    /** The release the user was on: the one right after the last unseen release. */
    private fun leftOff(): TimelineRelease? =
        releases.indexOfLast { it.isNew }.takeIf { it >= 0 }?.let { releases.getOrNull(it + 1) }

    private fun summaryRow(): TimelineRow.Summary? {
        // README-only releases are hidden from the list, so don't headline them either.
        val meaningful = releases.filter { it.sections.isNotEmpty() || it.isInstalled }
        val newOnes = meaningful.filter { it.isNew }
        val latest = newOnes.firstOrNull() ?: meaningful.firstOrNull() ?: releases.firstOrNull() ?: return null
        val digest = ReleaseDigest.of(newOnes.ifEmpty { listOf(latest) })
        val total = digest.changeCount
        val tally = ctx.resources.getQuantityString(R.plurals.changelog_change_count, total, total)
        // A local/dev build can be ahead of the newest release; that is not an upgrade path.
        val installedAhead = revision(installedTag) >= revision(latest.tag) && revision(latest.tag) > 0
        val isUpToDate = installedAhead || latest.isInstalled || installedTag.equals(latest.tag.removePrefix("v"), ignoreCase = true)
        val headline =
            when {
                newOnes.isNotEmpty() -> ctx.resources.getQuantityString(R.plurals.changelog_new_releases, newOnes.size, newOnes.size)
                isUpToDate -> ctx.getString(R.string.changelog_summary_up_to_date)
                else -> ctx.getString(R.string.update_available_title)
            }
        // After an update the installed version is the latest, so "from" is the version they were on.
        val leftOff = leftOff()
        val from =
            when {
                newOnes.isNotEmpty() && leftOff != null -> leftOff.tag.removePrefix("v")
                !latest.isInstalled && !installedAhead -> installedTag
                else -> null
            }
        return TimelineRow.Summary(from, latest.tag.removePrefix("v"), "$headline · $tally", digest)
    }

    private fun loadOlder() {
        if (exhausted || olderState != OlderState.IDLE) return
        olderState = OlderState.LOADING
        render()
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val page = UpdateChecker.fetchReleasesPage(nextPage)
            if (page == null) {
                olderState = OlderState.FAILED
            } else {
                val known = releases.map { it.tag }.toSet()
                val fresh = page.filter { it.tagName !in known }
                releases.addAll(
                    fresh.map {
                        TimelineRelease.from(ReleaseItem(it.tagName, it.publishedAt, it.body, isPrerelease = it.isPrerelease))
                    },
                )
                nextPage++
                if (page.size < PAGE_SIZE) exhausted = true
                olderState = OlderState.IDLE
                buildFilters()
            }
            render()
        }
    }

    companion object {
        private val VERSION_TOKEN = Regex("""\d+(?:\.\d+)+(?:\.r\d+)?""")
        private val REVISION = Regex("""r(\d+)""")

        /** The bare version inside a display name, e.g. "Shizuku+ 13.7.0.r2786" -> "13.7.0.r2786". */
        internal fun versionToken(name: String): String = VERSION_TOKEN.find(name)?.value ?: name.removePrefix("v")

        /** The CI revision (the number after ".r"), or 0 when absent. */
        internal fun revision(tag: String): Int =
            REVISION
                .find(tag)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull() ?: 0

        private const val EXPAND_ALL_ID = 1000
        private const val PAGE_SIZE = 15
        private const val MIN_FOR_MORE = 10
    }
}
