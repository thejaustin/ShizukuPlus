package af.shizuku.manager.home.changelog

import androidx.annotation.DrawableRes

/** One entry of the "highlights" list: a short headline, what it means, its category and an icon for its topic. */
data class DigestHighlight(
    val kind: ChangeKind,
    val headline: String,
    val detail: String? = null,
    @DrawableRes val icon: Int = kind.icon,
)

/**
 * Every change across a set of releases, merged into one list per category. This is what someone who
 * skipped 1 or 100 releases sees first, instead of reading each release on its own.
 */
data class ReleaseDigest(
    val releaseCount: Int,
    val groups: List<ChangeSection>,
    /** The few biggest changes. Everything else is in [groups]. */
    val highlights: List<DigestHighlight>,
) {
    val changeCount: Int get() = groups.sumOf { it.items.size }

    /** The digest as Markdown, for the Classic style. */
    fun toMarkdown(label: (ChangeKind) -> String): String =
        groups.joinToString("\n\n") { g ->
            "### ${label(g.kind)} (${g.items.size})\n\n" + g.items.joinToString("\n") { "- $it" }
        }

    companion object {
        private const val MAX_HIGHLIGHTS = 3

        /** Slots kept for security and UI changes when features alone would fill the list. */
        private const val RESERVED = 1

        /** "13.7.0.r3470: subject" lines the parser takes from a rollup table; the release itself is in the digest. */
        private val ROLLUP_ITEM = Regex("""^v?\d+(\.\d+)+\.r\d+: """)
        private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

        /** The releases a digest should cover: the unseen ones, else the installed one, else the newest. */
        fun pool(releases: List<TimelineRelease>): List<TimelineRelease> =
            releases.filter { it.isNew }.ifEmpty {
                listOfNotNull(releases.firstOrNull { it.isInstalled } ?: releases.firstOrNull())
            }

        /** @param releases newest first; when two releases describe the same change, the newest wording wins. */
        fun of(releases: List<TimelineRelease>): ReleaseDigest {
            val all = releases.flatMap { r -> r.sections.flatMap { s -> s.items.map { s.kind to it } } }
            val hasCurated = all.any { isCurated(it.second) }
            val seen = mutableSetOf<String>()
            val merged =
                all
                    .filterNot { (_, text) ->
                        text == ChangelogParser.FILLER || (releases.size > 1 && ROLLUP_ITEM.containsMatchIn(text))
                    }.filter { (_, text) -> seen.add(keyOf(text)) }
                    .map { (kind, text) ->
                        // Bare commit subjects sit next to written notes: keep them, but out of the way.
                        val minor = kind == ChangeKind.DOCS || (hasCurated && !isCurated(text))
                        (if (minor) ChangeKind.OTHER else kind) to text
                    }.ifEmpty { all.take(1) }
            val groups =
                ChangeKind.values().mapNotNull { kind ->
                    merged
                        .filter { it.first == kind }
                        .map { it.second }
                        .takeIf { it.isNotEmpty() }
                        ?.let { ChangeSection(kind, "", it) }
                }
            return ReleaseDigest(releases.size, groups, pickHighlights(groups))
        }

        private fun pickHighlights(groups: List<ChangeSection>): List<DigestHighlight> {
            fun of(kind: ChangeKind) =
                groups
                    .firstOrNull { it.kind == kind }
                    ?.items
                    .orEmpty()
                    .map {
                        // Security keeps its shield: that it is a security change matters more than the topic.
                        val icon = if (kind == ChangeKind.SECURITY) kind.icon else ChangeTopic.match(it).icon ?: kind.icon
                        DigestHighlight(kind, ChangeSplitter.plainHeadline(it), ChangeSplitter.split(it).detail, icon)
                    }

            // Things anyone can use come before the ones hidden behind Experimental.
            val features = of(ChangeKind.FEATURE).sortedBy { it.headline.contains("experimental", ignoreCase = true) }
            val others = interleave(of(ChangeKind.SECURITY), of(ChangeKind.UI))
            if (features.isEmpty() && others.isEmpty()) {
                return of(ChangeKind.FIX).ifEmpty { of(ChangeKind.OTHER) }.take(MAX_HIGHLIGHTS)
            }
            val featureSlots = MAX_HIGHLIGHTS - minOf(RESERVED, others.size)
            val shownFeatures = features.take(featureSlots)
            return shownFeatures + others.take(MAX_HIGHLIGHTS - shownFeatures.size)
        }

        private fun <T> interleave(
            a: List<T>,
            b: List<T>,
        ): List<T> = (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }

        /** CHANGELOG entries open with a bold title; commit subjects don't. */
        private fun isCurated(text: String) = text.startsWith("**")

        private fun keyOf(text: String) =
            ChangeSplitter
                .plainHeadline(text)
                .lowercase()
                .replace("(experimental)", "")
                .replace(NOT_WORD, " ")
                .trim()
    }
}
