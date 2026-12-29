package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * The part of the app a change is about. A long section is shown as a few of these, so a release
 * with a hundred changes can be scanned. Declared in display order; [match] picks by wording.
 * [icon] is null where the topic says nothing about the change; show its category icon then.
 */
enum class ChangeTopic(
    @StringRes val label: Int,
    @DrawableRes val icon: Int?,
    words: String,
) {
    PROFILES(R.string.changelog_topic_profiles, R.drawable.ic_shield_person_24, """work profile|secure folder|cloned|dhizuku|device owner|profile owner|second user"""),
    DOCTOR(R.string.changelog_topic_doctor, R.drawable.ic_medical_services_24, """service doctor|doctor|wallet"""),
    STARTING(
        R.string.changelog_topic_starting,
        R.drawable.ic_power_settings_new_24,
        """start(s|ed|ing|up)?\b|restart|watchdog|wireless debugging|wireless adb|pairing|\badb\b|\bboot|battery|root mode|tcp|trusted wi-?fi|stays? running""",
    ),
    PLUGINS(R.string.changelog_topic_plugins, R.drawable.ic_extension_24, """plug-?in|modules?\b|add-?on|companion|compat hub|\bapi\b|\bsdk\b|command line|plus log|developers?\b|automation|tasker"""),
    LOOK(R.string.changelog_topic_look, R.drawable.ic_palette_24, """home\b|cards?\b|navigation bar|toolbar|theme|colou?r|icon|animation|motion|expressive|amoled|preview|haptic|dialog|layout|swipe"""),
    APPS(R.string.changelog_topic_apps, R.drawable.ic_nav_apps_24, """\bapps?\b|permission|grant|access|scope|install"""),
    UPDATES(R.string.changelog_topic_updates, R.drawable.ic_system_update_24, """update|release notes|what's new|backup|restore|settings|search|translation|language"""),
    MORE(R.string.changelog_topic_more, null, """(?!)"""),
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
        fun group(items: List<Change>): Map<ChangeTopic, List<Change>> {
            val groups = items.groupBy { match(it.text) }.toSortedMap()
            return if (groups.size < 2) emptyMap() else groups
        }
    }
}
