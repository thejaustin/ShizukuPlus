package af.shizuku.manager.home.changelog

import androidx.annotation.DrawableRes

/** One entry of the "highlights" list: a short headline, what it means, its category and an icon for its topic. */
data class DigestHighlight(
    val kind: ChangeKind,
    val headline: String,
    val detail: String? = null,
    @DrawableRes val icon: Int = kind.icon,
    val change: Change,
)

/**
 * Every change across a set of releases, merged into one list per category. This is what someone who
 * skipped 1 or 100 releases sees first, instead of reading each release on its own.
 */
data class ReleaseDigest(
    val releaseCount: Int,
    /** Every change once, under the category it is listed in. */
    val sections: List<ChangeSection>,
    /** The few biggest changes. Everything is in [groups]. */
    val highlights: List<DigestHighlight>,
) {
    val changeCount: Int get() = sections.sumOf { it.items.size }

    /** Changes per category, where one that is both a fix and a security change is in both. */
    val groups: List<ChangeSection> =
        ChangeKind.values().mapNotNull { kind ->
            sections
                .flatMap { it.items }
                .filter { kind in it.kinds }
                // What is mainly about this comes before what only touches it.
                .sortedBy { it.kind != kind }
                .takeIf { it.isNotEmpty() }
                ?.let { ChangeSection(kind, "", it) }
        }

    /** The digest as Markdown, for the Classic style. */
    fun toMarkdown(label: (ChangeKind) -> String): String =
        sections.joinToString("\n\n") { g ->
            "### ${label(g.kind)} (${g.items.size})\n\n" + g.items.joinToString("\n") { "- ${it.text}" }
        }

    companion object {
        private const val MAX_HIGHLIGHTS = 3

        /** Slots kept for security, privacy and UI changes when features alone would fill the list. */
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
            val all = releases.flatMap { r -> r.sections.flatMap { s -> s.items } }
            val hasCurated = all.any { isCurated(it.text) }
            val seen = mutableSetOf<String>()
            val merged =
                all
                    .filterNot { it.text == ChangelogParser.FILLER || (releases.size > 1 && ROLLUP_ITEM.containsMatchIn(it.text)) }
                    .filter { seen.add(keyOf(it.text)) }
                    .map {
                        // Bare commit subjects sit next to written notes: keep them, but out of the way.
                        val minor = it.kind == ChangeKind.DOCS || (hasCurated && !isCurated(it.text))
                        if (minor) it.copy(kind = ChangeKind.OTHER, also = emptySet()) else it
                    }.ifEmpty { all.take(1) }
            val sections =
                ChangeKind.values().mapNotNull { kind ->
                    merged
                        .filter { it.kind == kind }
                        .sortedBy { it.isExperimental }
                        .takeIf { it.isNotEmpty() }
                        ?.let { ChangeSection(kind, "", it) }
                }
            return ReleaseDigest(releases.size, sections, pickHighlights(sections))
        }

        private fun pickHighlights(sections: List<ChangeSection>): List<DigestHighlight> {
            fun of(kind: ChangeKind): List<DigestHighlight> {
                val own = kind == ChangeKind.SECURITY || kind == ChangeKind.PRIVACY
                return sections
                    .flatMap { it.items }
                    // A security fix competes for the security slot; a feature already has its own.
                    .filter { it.kind == kind || (own && kind in it.kinds && it.kind != ChangeKind.FEATURE) }
                    .sortedBy { it.kind != kind }
                    .map {
                        // Security and privacy keep their own icon: that matters more than the topic.
                        val icon = if (own) kind.icon else ChangeTopic.match(it.text).icon ?: kind.icon
                        DigestHighlight(kind, it.plainHeadline, it.detail, icon, it)
                    }
            }

            val features = of(ChangeKind.FEATURE)
            val others = interleave(interleave(of(ChangeKind.SECURITY), of(ChangeKind.PRIVACY)), of(ChangeKind.UI)).distinctBy { it.change.text }
            if (features.isEmpty() && others.isEmpty()) {
                return of(ChangeKind.FIX).ifEmpty { of(ChangeKind.DEVELOPER) }.ifEmpty { of(ChangeKind.OTHER) }.take(MAX_HIGHLIGHTS)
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
