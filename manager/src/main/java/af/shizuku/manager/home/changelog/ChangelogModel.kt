package af.shizuku.manager.home.changelog

import af.shizuku.manager.BuildConfig
import af.shizuku.manager.R
import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * What sort of change something is; drives the icon, tone and filter chips. Declared in display order.
 * [label] names a list of them, [tag] a single change.
 */
enum class ChangeKind(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @StringRes val tag: Int = label,
) {
    FEATURE(R.string.changelog_kind_features, R.drawable.ic_sparkle_24, R.string.changelog_tag_new),
    SECURITY(R.string.changelog_kind_security, R.drawable.ic_shield_24),
    PRIVACY(R.string.changelog_kind_privacy, R.drawable.ic_visibility_off_24),
    FIX(R.string.changelog_kind_fixes, R.drawable.ic_bug_report_24, R.string.changelog_tag_fix),
    UI(R.string.changelog_kind_ui, R.drawable.ic_palette_24),
    DEVELOPER(R.string.changelog_kind_developer, R.drawable.ic_code_24),
    DOCS(R.string.changelog_kind_docs, R.drawable.ic_article_24),
    OTHER(R.string.changelog_kind_other, R.drawable.ic_build_24),
}

/**
 * One change. It is listed once, under [kind]; [also] holds what else it is (a fix that is also a
 * security fix), so filters and labels can show it there too.
 */
data class Change(
    val text: String,
    val kind: ChangeKind,
    val also: Set<ChangeKind> = emptySet(),
    val isExperimental: Boolean = false,
    /** The setting this change is about, for a "Try it" button. */
    val settingKey: String? = null,
) {
    val kinds: Set<ChangeKind> get() = also + kind

    /** The title without "(experimental)", which is shown as a label instead. */
    val headline: String get() = ChangeLabels.withoutExperimental(ChangeSplitter.split(text).headline)
    val plainHeadline: String get() = ChangeLabels.withoutExperimental(ChangeSplitter.plainHeadline(text))
    val detail: String? get() = ChangeSplitter.split(text).detail
}

data class ChangeSection(
    val kind: ChangeKind,
    val title: String,
    val items: List<Change>,
)

data class TimelineRelease(
    val tag: String,
    val date: String,
    val sections: List<ChangeSection>,
    val isNew: Boolean,
    val isInstalled: Boolean,
    val isLatest: Boolean,
    val isPrerelease: Boolean,
    /** The first release the user had already seen: everything above it is what an update added. */
    val isLeftOff: Boolean = false,
) {
    val changeCount: Int get() = sections.sumOf { it.items.size }

    fun count(kind: ChangeKind): Int = sections.sumOf { s -> s.items.count { kind in it.kinds } }

    companion object {
        /** VERSION_NAME carries the app name ("Shizuku+ 13.7.0.r2786"); release tags are bare versions. */
        internal val installedTag = TimelineChangelogController.versionToken(BuildConfig.VERSION_NAME)

        fun from(item: ReleaseItem): TimelineRelease =
            TimelineRelease(
                tag = item.tag,
                date = item.date,
                sections = ChangelogParser.parse(item.body).let { if (isNotInstalledYet(item.tag)) it.withoutSettings() else it },
                isNew = item.isNew,
                isInstalled = item.tag.removePrefix("v") == installedTag,
                isLatest = false,
                isPrerelease = item.isPrerelease,
            )

        /** Nothing in a release that isn't installed yet can be tried. */
        private fun isNotInstalledYet(tag: String): Boolean {
            val installed = TimelineChangelogController.revision(installedTag)
            return installed > 0 && TimelineChangelogController.revision(tag) > installed
        }

        private fun List<ChangeSection>.withoutSettings() =
            map { s -> s.copy(items = s.items.map { it.copy(settingKey = null) }) }
    }
}

enum class ChangelogSort(
    @StringRes val label: Int,
) {
    NEWEST(R.string.changelog_sort_newest),
    OLDEST(R.string.changelog_sort_oldest),
    MOST_CHANGES(R.string.changelog_sort_most_changes),
    ;

    fun apply(releases: List<TimelineRelease>): List<TimelineRelease> =
        when (this) {
            NEWEST -> releases
            OLDEST -> releases.reversed()
            MOST_CHANGES -> releases.sortedByDescending { it.changeCount }
        }
}
