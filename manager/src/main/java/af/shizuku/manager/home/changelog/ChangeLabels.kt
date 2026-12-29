package af.shizuku.manager.home.changelog

/**
 * Decides which labels a change gets. An entry can say so itself, in a comment GitHub hides:
 * `<!--labels: fix, security-->` (the first one is where it's listed). Without one the section it
 * sits in decides, and its wording adds what else it is. A missing label is better than a wrong
 * one, so outside the title only unmistakable words count.
 */
object ChangeLabels {
    private val LABELS = Regex("""<!--\s*labels:\s*(.*?)\s*-->""", RegexOption.IGNORE_CASE)
    private val SETTING = Regex("""<!--\s*try:\s*([\w.]+)\s*-->""", RegexOption.IGNORE_CASE)
    private val EXPERIMENTAL = Regex("""\s*\(experimental\)""", RegexOption.IGNORE_CASE)
    private val COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)

    private val PRIVACY_TITLE =
        Regex("""privacy|\bprivate\b|personal data|\blocation\b|\blogs?\b|crash[- ]report|telemetry|tracking|secrets?\b""", RegexOption.IGNORE_CASE)
    private val PRIVACY_TEXT = Regex("""privacy|personal data|telemetry""", RegexOption.IGNORE_CASE)
    private val SECURITY_TEXT =
        Regex("""\bsecurity\b(?! patch)|vulnerab|exploit|signature|spoof|tamper|encrypt|\bfake\b|tap-jack""", RegexOption.IGNORE_CASE)
    private val LOOK_TITLE =
        Regex("""home\b|cards?\b|navigation bar|\bnav\b|toolbar|theme|colou?r|\bicons?\b|animation|motion|expressive|amoled|preview|haptic|dialog|layout""", RegexOption.IGNORE_CASE)

    /** Names an entry may use in its `labels:` comment. check_coverage.py checks against the same list. */
    private val NAMES =
        mapOf(
            "new" to ChangeKind.FEATURE,
            "security" to ChangeKind.SECURITY,
            "privacy" to ChangeKind.PRIVACY,
            "fix" to ChangeKind.FIX,
            "look" to ChangeKind.UI,
            "developer" to ChangeKind.DEVELOPER,
        )

    /**
     * @param raw the entry as written, comments included
     * @param text the wording the app shows for it
     * @param listed the category its section or wording gave it
     */
    fun label(
        raw: String,
        text: String,
        listed: ChangeKind,
    ): Change {
        val split = ChangeSplitter.split(COMMENT.replace(raw, ""))
        val kinds = written(raw) ?: guess(split, listed)
        return Change(
            text = text,
            kind = kinds.first(),
            also = kinds.drop(1).toSet(),
            isExperimental = EXPERIMENTAL.containsMatchIn(split.headline) || EXPERIMENTAL.containsMatchIn(ChangeSplitter.split(text).headline),
            settingKey = SETTING.find(raw)?.groupValues?.get(1),
        )
    }

    fun withoutExperimental(headline: String) = EXPERIMENTAL.replace(headline, "")

    private fun written(raw: String): List<ChangeKind>? =
        LABELS
            .find(raw)
            ?.groupValues
            ?.get(1)
            ?.split(',')
            ?.mapNotNull { NAMES[it.trim().lowercase()] }
            ?.distinct()
            ?.ifEmpty { null }

    private fun guess(
        split: SplitChange,
        listed: ChangeKind,
    ): List<ChangeKind> {
        // Commit subjects are too terse to guess from, and nobody labels docs or app APIs.
        if (split.detail == null || listed in UNGUESSED) return listOf(listed)
        val title = split.headline
        val all = "$title ${split.detail}"
        val private = PRIVACY_TITLE.containsMatchIn(title)
        val secure = SECURITY_TEXT.containsMatchIn(all)
        // Notes keep security and privacy under one heading; the title tells them apart.
        if (listed == ChangeKind.SECURITY) {
            return when {
                private -> listOfNotNull(ChangeKind.PRIVACY, ChangeKind.SECURITY.takeIf { secure })
                else -> listOfNotNull(listed, ChangeKind.PRIVACY.takeIf { PRIVACY_TITLE.containsMatchIn(all) })
            }
        }
        return listOfNotNull(
            listed,
            ChangeKind.SECURITY.takeIf { secure },
            ChangeKind.PRIVACY.takeIf { private || PRIVACY_TEXT.containsMatchIn(all) },
            ChangeKind.UI.takeIf { LOOK_TITLE.containsMatchIn(title) },
        ).distinct()
    }

    private val UNGUESSED = setOf(ChangeKind.OTHER, ChangeKind.DOCS, ChangeKind.DEVELOPER)
}
