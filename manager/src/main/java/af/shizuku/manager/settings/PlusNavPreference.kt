package af.shizuku.manager.settings

import android.content.Context
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.MaterialColors

/** A row that opens a page of Plus features, labelled PLUS. */
class PlusNavPreference(
    context: Context,
    attrs: AttributeSet?,
) : Preference(context, attrs) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val titleView = holder.findViewById(android.R.id.title) as? TextView ?: return
        titleView.isSingleLine = false
        val background = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFE8DEF8.toInt())
        val foreground = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF21005D.toInt())
        titleView.appendBadges(listOf(Triple("PLUS", background, foreground)))
    }
}
