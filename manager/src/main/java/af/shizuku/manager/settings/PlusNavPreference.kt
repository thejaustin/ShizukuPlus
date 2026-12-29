package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.content.Context
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.MaterialColors

/** A row that opens a page of Plus features, labelled PLUS, or EXP with `app:badgeType="experimental"`. */
class PlusNavPreference(
    context: Context,
    attrs: AttributeSet?,
) : Preference(context, attrs) {
    private val experimental: Boolean

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.PlusFeaturePreference)
        experimental = a.getInt(R.styleable.PlusFeaturePreference_badgeType, 0) == BADGE_EXPERIMENTAL
        a.recycle()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val titleView = holder.findViewById(android.R.id.title) as? TextView ?: return
        titleView.isSingleLine = false
        if (experimental) {
            val bg = MaterialColors.getColor(context, com.google.android.material.R.attr.colorTertiaryContainer, 0xFFFFD8E4.toInt())
            val fg = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnTertiaryContainer, 0xFF31111D.toInt())
            titleView.appendBadges(listOf(Triple("EXP", bg, fg)))
            return
        }
        val background = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFE8DEF8.toInt())
        val foreground = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF21005D.toInt())
        titleView.appendBadges(listOf(Triple("PLUS", background, foreground)))
    }

    private companion object {
        /** The "experimental" value of badgeType in attrs.xml. */
        const val BADGE_EXPERIMENTAL = 3
    }
}
