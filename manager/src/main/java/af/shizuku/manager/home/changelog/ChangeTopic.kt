package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import androidx.annotation.StringRes

/**
 * The part of the app a change is about. A long section is shown as a few of these, so a release
 * with a hundred changes can be scanned. Declared in display order; [match] picks by wording.
 */
enum class ChangeTopic(
    @StringRes val label: Int,
    words: String,
) {
    PROFILES(R.string.changelog_topic_profiles, """work profile|secure folder|cloned|dhizuku|device owner|profile owner|second user"""),
    DOCTOR(R.string.changelog_topic_doctor, """service doctor|doctor|wallet"""),
    STARTING(
        R.string.changelog_topic_starting,
        """start(s|ed|ing|up)?\b|restart|watchdog|wireless debugging|wireless adb|pairing|\badb\b|\bboot|battery|root mode|tcp|trusted wi-?fi|stays? running""",
    ),
    PLUGINS(R.string.changelog_topic_plugins, """plug-?in|modules?\b|add-?on|companion|compat hub|\bapi\b|\bsdk\b|command line|plus log|developers?\b|automation|tasker"""),
    LOOK(R.string.changelog_topic_look, """home\b|cards?\b|navigation bar|toolbar|theme|colou?r|icon|animation|motion|expressive|amoled|preview|haptic|dialog|layout|swipe"""),
    APPS(R.string.changelog_topic_apps, """\bapps?\b|permission|grant|access|scope|install"""),
    UPDATES(R.string.changelog_topic_updates, """update|release notes|what's new|backup|restore|settings|search|translation|language"""),
    MORE(R.string.changelog_topic_more, """(?!)"""),
    ;

    private val pattern = Regex(words, RegexOption.IGNORE_CASE)

    companion object {
        /** The headline says what a change is about; the detail only decides when the headline doesn't. */
        fun match(text: String): ChangeTopic {
            val split = ChangeSplitter.split(text)
            return entries.firstOrNull { it.pattern.containsMatchIn(split.headline) }
                ?: split.detail?.let { d -> entries.firstOrNull { it.pattern.containsMatchIn(d) } }
                ?: MORE
        }

        /** Changes by topic, or empty when there is only one topic and grouping would add nothing. */
        fun group(items: List<String>): Map<ChangeTopic, List<String>> {
            val groups = items.groupBy(::match).toSortedMap()
            return if (groups.size < 2) emptyMap() else groups
        }
    }
}
