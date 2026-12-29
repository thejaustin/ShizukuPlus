package af.shizuku.manager.home.changelog

/**
 * Splits a GitHub release body (markdown headings + bullet lists) into categorised sections.
 * Anything before the first heading lands in an "Other" section; the "Recent Releases" digest
 * appended to old release bodies is dropped.
 */
object ChangelogParser {
    private val HEADING = Regex("""^#{2,4}\s+(.+?)\s*$""")
    private val BULLET = Regex("""^\s*[-*•+]\s+(.+)$""")
    private val COMMIT_HASH =
        Regex("""\s+\(\[?[0-9a-f]{7,40}\]?(\([^)]+\))?\)\s*$|\s+\([0-9a-f]{7,40}\)\s*$""")
    private val CC_PREFIX =
        Regex(
            """^(fix|feat|chore|refactor|perf|test|docs|build|ci|style|revert|i18n)(\([^)]+\))?!?:\s*""",
            RegexOption.IGNORE_CASE,
        )

    // "...; feat(x): ..." - split where a new conventional-commit subject starts after a ';'.
    private val SPLIT_BEFORE_COMMIT =
        Regex(""";\s+(?=(?:fix|feat|chore|refactor|perf|test|docs|build|ci|style|revert|i18n)(?:\([^)]+\))?!?:)""", RegexOption.IGNORE_CASE)
    private val UI_SCOPE = Regex("""ui|ux|icon|theme|m3e|style|design|layout|animation|widget|dialog|settings""")
    private val FIX_WORDS = Regex("""^(fix|fixed|fixes|resolve[sd]?|repair|patch|prevent|stop|avoid|handle|correct|restore|re-?coerce|keep|make)\b|\bcrash|\bnpe\b|\bregression|\bbug\b|not working|broken|no longer|\bto fix\b|verifyerror|\b404\b""")
    private val UI_WORDS = Regex("""\b(ui|ux|themes?|theming|icons?|animations?|haptics?|layout|dialogs?|colou?rs?|typography|m3e?|design|polish|screens?|cards?|chips?|buttons?|switch(es)?|dark mode|fonts?|titles?|search|about|navigation|oled)\b""")
    private val FEATURE_WORDS = Regex("""^(add|added|adds|new|introduce[sd]?|support|supports|implement(ed)?|enable[sd]?|allow|auto|expand|unify|let|use|scope|improve[sd]?)\b|\bfeature\b|auto-""")
    private val DOCS_WORDS = Regex("""\b(readme|docs?|documentation|changelog|wiki|translat\w*|devlog|ai_devlog|i18n|locali[sz]\w*)\b""")

    private val APP_NOTE = Regex("""<!--\s*app:\s*(.*?)\s*-->""", RegexOption.DOT_MATCHES_ALL)
    private val HTML_COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val ISSUE_REF = Regex("""\s*\((?:\[#\d+\]\([^)]*\)|thanks (?:to )?@[\w-]+(?:(?:, | and )@[\w-]+)*)(?:,\s*(?:\[#\d+\]\([^)]*\)|thanks (?:to )?@[\w-]+(?:(?:, | and )@[\w-]+)*))*\)""")
    private val SENTENCE_END = Regex("""[.!?](?=\s|$)""")
    private const val SHORT_ENTRY = 150

    /** Stands in for a release whose notes hold nothing for users. */
    internal const val FILLER = "Maintenance and stability updates"

    /** How release notes on GitHub mark such a release (scripts/notes/apply_notes.py). */
    private const val MAINTENANCE_ENTRY = "**Maintenance build**"
    private val UI_HEADING = Regex("""\b(ui|ux)\b|visual|design|polish|appearance|look & feel|🎨""")
    private val NOISE_WORDS = Regex("""\b(readme(\.md)?|crowdin|dependabot|translation[s]?)\b""", RegexOption.IGNORE_CASE)

    fun parse(body: String): List<ChangeSection> {
        val hasCuratedNotes =
            body.contains("## What's new") &&
                body.substringAfter("## What's new").substringBefore("<details>").lines().any { line ->
                    Regex("""^[-*•+]\s+\S+""").containsMatchIn(line.trim())
                }
        val effectiveBody =
            if (hasCuratedNotes) {
                val beforeDetails = body.substringBefore("<details>")
                val afterDetails = if (body.contains("</details>")) body.substringAfter("</details>") else ""
                beforeDetails + "\n\n" + afterDetails
            } else {
                body
            }

        val unwrapped =
            effectiveBody
                .replace(Regex("""<details>\s*<summary>(.*?)</summary>""", RegexOption.IGNORE_CASE), "\n\n### $1\n\n")
                .replace(Regex("""</details>""", RegexOption.IGNORE_CASE), "")

        val cleaned = unwrapped.substringBefore("## 📦 Recent Releases").lines()
        val classified = mutableListOf<Change>()
        var title = ""
        // "#### Server" under "### Bug Fixes" is still a list of fixes.
        var parentKind: ChangeKind? = null
        var items = mutableListOf<String>()
        var pending: StringBuilder? = null

        fun flushPending() {
            pending
                ?.toString()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { items.add(it) }
            pending = null
        }

        fun flushSection() {
            flushPending()
            val headingKind = parentKind ?: kindOfHeading(title)
            for (raw in items) {
                for (piece in splitCommits(raw)) {
                    if (piece.startsWith(MAINTENANCE_ENTRY)) {
                        classified.add(Change(FILLER, ChangeKind.OTHER))
                        continue
                    }
                    // Filter out README and bot housekeeping; written entries ("**Title**") are for users.
                    if (!piece.startsWith("**") && NOISE_WORDS.containsMatchIn(piece)) continue
                    classified.add(ChangeLabels.label(piece, clean(piece), classify(piece, headingKind)))
                }
            }
            items = mutableListOf()
        }

        for (line in cleaned) {
            val h = HEADING.matchEntire(line)
            if (h != null) {
                flushSection()
                parentKind =
                    if (line.startsWith("####")) {
                        (parentKind ?: kindOfHeading(title)).takeIf { it == ChangeKind.FIX || it == ChangeKind.SECURITY }
                    } else {
                        null
                    }
                title = h.groupValues[1]
                continue
            }
            if (line.startsWith("# ")) continue
            val b = BULLET.matchEntire(line)
            if (b != null) {
                flushPending()
                pending = StringBuilder(b.groupValues[1])
            } else if (pending != null && line.isNotBlank() && line.startsWith("  ")) {
                pending!!.append(' ').append(line.trim())
            } else if (line.isBlank()) {
                flushPending()
            }
        }
        flushSection()

        // Fallback: If no classified sections were produced from the primary body,
        // extract highlights from the recent releases table/rollup.
        if (classified.isEmpty() && unwrapped.contains("## 📦 Recent Releases")) {
            val recentPart = unwrapped.substringAfter("## 📦 Recent Releases")
            val tableRowRegex = Regex("""\|\s*\[([^\]]+)\]\([^)]+\)[^|]*\|\s*([^|]+)\|""")
            for (line in recentPart.lines()) {
                val match = tableRowRegex.find(line) ?: continue
                val tag = match.groupValues[1].trim()
                val subj = match.groupValues[2].trim()
                if (subj.isBlank() || subj.equals("Highlight", ignoreCase = true) || NOISE_WORDS.containsMatchIn(subj)) continue
                val desc = "$tag: $subj"
                classified.add(ChangeLabels.label(desc, clean(desc), classify(subj, null)))
            }
        }

        if (classified.isEmpty()) {
            classified.add(Change(FILLER, ChangeKind.OTHER))
        }

        val order = ChangeKind.values()
        return classified
            .groupBy { it.kind }
            // Things anyone can use come before the ones hidden behind Experimental.
            .map { (kind, list) -> ChangeSection(kind, "", list.distinctBy { it.text }.sortedBy { it.isExperimental }) }
            .sortedBy { order.indexOf(it.kind) }
    }

    /**
     * Older release notes are one "Other" list of commit subjects, often several joined by ";" in a
     * single bullet. Split those so each change gets its own tag.
     */
    private fun splitCommits(raw: String): List<String> {
        val body = COMMIT_HASH.replace(raw.trim(), "")
        val parts = body.split(SPLIT_BEFORE_COMMIT).map { it.trim().trimEnd(';').trim() }.filter { it.isNotEmpty() }
        return parts.ifEmpty { listOf(body) }
    }

    /** Tag for one change: its own conventional prefix first, then the heading, then its wording. */
    private fun classify(
        text: String,
        headingKind: ChangeKind?,
    ): ChangeKind {
        CC_PREFIX.find(text)?.let { m ->
            val type = m.groupValues[1].lowercase()
            val scope = m.groupValues[2].lowercase()
            val uiScope = UI_SCOPE.containsMatchIn(scope)
            return when (type) {
                "fix", "revert" -> ChangeKind.FIX
                "feat" -> if (uiScope) ChangeKind.UI else ChangeKind.FEATURE
                "style" -> ChangeKind.UI
                "docs" -> ChangeKind.DOCS
                "perf" -> ChangeKind.FIX
                else -> if (uiScope) ChangeKind.UI else ChangeKind.OTHER
            }
        }
        if (headingKind != null && headingKind != ChangeKind.OTHER) return headingKind
        return inferFromWording(text)
    }

    private fun inferFromWording(text: String): ChangeKind {
        val t = text.lowercase()
        return when {
            FIX_WORDS.containsMatchIn(t) -> ChangeKind.FIX
            UI_WORDS.containsMatchIn(t) -> ChangeKind.UI
            FEATURE_WORDS.containsMatchIn(t) -> ChangeKind.FEATURE
            DOCS_WORDS.containsMatchIn(t) -> ChangeKind.DOCS
            else -> ChangeKind.OTHER
        }
    }

    private fun kindOfHeading(heading: String): ChangeKind? {
        if (heading.isBlank()) return null
        val h = heading.lowercase()
        return when {
            "developer" in h -> ChangeKind.DEVELOPER
            "security" in h || "privacy" in h || "🔒" in h -> ChangeKind.SECURITY
            "fix" in h || "bug" in h || "crash" in h || "performance" in h -> ChangeKind.FIX
            "feat" in h || "added" in h || "new" in h || "enhanc" in h || "highlight" in h || "✨" in h -> ChangeKind.FEATURE
            UI_HEADING.containsMatchIn(h) -> ChangeKind.UI
            "doc" in h || "📖" in h || "📚" in h -> ChangeKind.DOCS
            h == "other" || h == "misc" -> null
            else -> null
        }
    }

    /**
     * In-app notes are for people who don't know how Android works underneath, so they read shorter
     * than the GitHub notes. An entry can carry its own wording as `<!--app: ... -->` (GitHub hides
     * it); without one, a long CHANGELOG-style entry ("**Title** - what it does. Technical
     * detail...") shows its title and first sentence, and issue links are dropped.
     */
    private fun plainWording(text: String): String {
        APP_NOTE.find(text)?.let { return it.groupValues[1].trim() }
        val noComments = HTML_COMMENT.replace(text, "").trim()
        val withoutRefs = ISSUE_REF.replace(noComments, "").trim()
        if (!withoutRefs.startsWith("**") || withoutRefs.length <= SHORT_ENTRY) return withoutRefs
        val dash = withoutRefs.indexOf(" — ").takeIf { it > 0 } ?: return withoutRefs
        val sentenceEnd = SENTENCE_END.find(withoutRefs, dash + 3)?.range?.first ?: return withoutRefs
        return withoutRefs.substring(0, sentenceEnd + 1)
    }

    /** Plain wording for every bullet of a raw body, for dialogs that render the markdown as-is. */
    fun plainify(body: String): String =
        body.lines().joinToString("\n") { line ->
            val b = BULLET.matchEntire(line)
            if (b != null) "- " + plainWording(b.groupValues[1]) else HTML_COMMENT.replace(line, "")
        }

    private fun clean(text: String): String {
        val noHash = COMMIT_HASH.replace(plainWording(text.trim()), "")
        val stripped = CC_PREFIX.replaceFirst(noHash, "")
        return stripped.replaceFirstChar { it.uppercase() }
    }
}
