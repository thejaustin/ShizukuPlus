package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.update.UpdateChecker
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.useTextAppearance
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

sealed class TimelineRow {
    data class Summary(
        val fromLabel: String?,
        val toLabel: String,
        val headline: String,
        val tally: String,
        val digest: ReleaseDigest,
    ) : TimelineRow()

    data class Release(
        val release: TimelineRelease,
        val isFirst: Boolean,
        val isLast: Boolean,
    ) : TimelineRow()

    object Loading : TimelineRow()

    object Failed : TimelineRow()
}

class ChangelogTimelineAdapter(
    private val onLink: (String) -> Unit,
    private val onRetryOlder: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<TimelineRow> = emptyList()
    private val digestState = ChangeDigestView.State()
    private val expandedTags = mutableSetOf<String>()

    // Section cards start closed (or open, while a filter or "Expand all" asks for it); this holds
    // the "tag|kind" ones the reader switched the other way.
    private var sectionsOpen = false
    private val toggledSections = mutableSetOf<String>()
    private val fullSections = mutableSetOf<String>() // "tag|kind" sections opened past the preview
    private val openChanges = mutableSetOf<String>() // "tag|hash" changes whose detail is fully open

    // Newest first; the installed release's place in it, for the update path on the rail.
    private var releaseOrder: List<String> = emptyList()
    private var installedPos = -1

    fun submit(
        newRows: List<TimelineRow>,
        openSections: Boolean,
    ) {
        rows = newRows
        openSectionsByDefault(openSections || allExpanded)
        releaseOrder = newRows.filterIsInstance<TimelineRow.Release>().map { it.release.tag }
        val releaseRows = newRows.filterIsInstance<TimelineRow.Release>()
        // The path to light runs up from where the user was (after an update) or from the installed
        // release (update still pending).
        installedPos = releaseRows.indexOfFirst { it.release.isLeftOff }.takeIf { it >= 0 }
            ?: releaseRows.indexOfFirst { it.release.isInstalled }
        notifyDataSetChanged()
    }

    private fun openSectionsByDefault(open: Boolean) {
        if (sectionsOpen == open) return
        sectionsOpen = open
        toggledSections.clear()
    }

    /** Opens (or closes) every release and every section in it at once. */
    fun setAllExpanded(expand: Boolean) {
        expandedTags.clear()
        if (expand) expandedTags.addAll(releaseOrder)
        openSectionsByDefault(expand)
        notifyDataSetChanged()
    }

    val allExpanded: Boolean get() = releaseOrder.isNotEmpty() && expandedTags.containsAll(releaseOrder)

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) =
        when (rows[position]) {
            is TimelineRow.Summary -> 0
            is TimelineRow.Release -> 1
            TimelineRow.Loading, TimelineRow.Failed -> 2
        }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            0 -> SummaryHolder(inflater.inflate(R.layout.item_changelog_summary, parent, false))
            1 -> ReleaseHolder(inflater.inflate(R.layout.item_changelog_release, parent, false))
            else -> FooterHolder(inflater.inflate(R.layout.item_changelog_footer, parent, false))
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
    ) {
        when (val row = rows[position]) {
            is TimelineRow.Summary -> (holder as SummaryHolder).bind(row)
            is TimelineRow.Release -> (holder as ReleaseHolder).bind(row)
            TimelineRow.Loading -> (holder as FooterHolder).bind(failed = false)
            TimelineRow.Failed -> (holder as FooterHolder).bind(failed = true)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        (holder as? FooterHolder)?.stop()
        (holder as? ReleaseHolder)?.stop()
    }

    private fun color(
        view: View,
        attr: Int,
    ) = ChangeRows.color(view, attr)

    // ---- Summary -----------------------------------------------------------------------------

    inner class SummaryHolder(
        v: View,
    ) : RecyclerView.ViewHolder(v) {
        private val headline = v.findViewById<TextView>(R.id.headline)
        private val tally = v.findViewById<TextView>(R.id.tally)
        private val digest = v.findViewById<ChangeDigestView>(R.id.digest)

        fun bind(row: TimelineRow.Summary) {
            ChangeRows.bindVersionPath(itemView, row.fromLabel, row.toLabel)
            headline.text = row.headline
            tally.text = row.tally
            tally.visibility = if (row.tally.isBlank()) View.GONE else View.VISIBLE
            digest.bind(row.digest, digestState, onColoredCard = true, onLink = onLink)
        }
    }

    // ---- Release -----------------------------------------------------------------------------

    inner class ReleaseHolder(
        v: View,
    ) : RecyclerView.ViewHolder(v) {
        private val rail = v.findViewById<TimelineRailView>(R.id.rail)
        private val header = v.findViewById<View>(R.id.header)
        private val version = v.findViewById<TextView>(R.id.version)
        private val badges = v.findViewById<LinearLayout>(R.id.badges)
        private val chevron = v.findViewById<ImageView>(R.id.chevron)
        private val summary = v.findViewById<TextView>(R.id.summary)
        private val sections = v.findViewById<LinearLayout>(R.id.sections)

        init {
            with(af.shizuku.manager.utils.MotionUtils) { header.applySpringTouch(scale = 0.98f) }
        }

        fun stop() {
            rail.setPulsing(false)
            rail.setFlowing(false)
        }

        fun bind(row: TimelineRow.Release) {
            val r = row.release
            val outline = color(itemView, com.google.android.material.R.attr.colorOutline)
            val outlineVariant = color(itemView, com.google.android.material.R.attr.colorOutlineVariant)
            val primary = color(itemView, androidx.appcompat.R.attr.colorPrimary)
            val active = r.isLatest || r.isInstalled || r.isNew || r.isLeftOff
            val node = if (active) primary else outline
            rail.isFirst = row.isFirst
            rail.isLast = row.isLast
            rail.filled = active
            rail.isNewNode = r.isNew
            rail.setColors(outlineVariant, node, ColorUtils.setAlphaComponent(node, 0x33), primary)
            rail.setPulsing(r.isLatest && ShizukuSettings.isExpressiveAnimationsEnabled())
            // Behind on updates: light the rail from the installed release up to the latest.
            val pos = releaseOrder.indexOf(r.tag)
            val behind = installedPos > 0 && pos >= 0
            rail.highlightAbove = behind && pos in 1..installedPos
            rail.highlightBelow = behind && pos < installedPos
            rail.setFlowing((rail.highlightAbove || rail.highlightBelow) && ShizukuSettings.isExpressiveAnimationsEnabled())

            version.text = r.tag
            bindBadges(r)
            summary.text = summaryLine(r)

            val expanded = r.tag in expandedTags
            with(af.shizuku.manager.utils.MotionUtils) { chevron.cancelAllSprings() }
            chevron.rotation = if (expanded) 180f else 0f
            rail.setOpen(expanded, animate = false)
            renderSections(r, expanded)

            header.setOnClickListener {
                HapticUtils.segmentTick(it)
                val open = if (expandedTags.remove(r.tag)) false else expandedTags.add(r.tag)
                if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                    ChangeRows.animateChange(itemView.parent as? View)
                    with(af.shizuku.manager.utils.MotionUtils) {
                        chevron.springTo(
                            androidx.dynamicanimation.animation.SpringAnimation.ROTATION,
                            if (open) 180f else 0f,
                            com.google.android.material.R.attr.motionSpringFastSpatial,
                        )
                    }
                } else {
                    chevron.rotation = if (open) 180f else 0f
                }
                rail.setOpen(open, animate = true)
                renderSections(r, open)
            }
        }

        private fun summaryLine(r: TimelineRelease): String {
            val ctx = itemView.context
            val parts = mutableListOf<String>()
            relativeDate(r.date)?.let { parts.add(it) }
            if (r.changeCount > 0) {
                parts.add(ctx.resources.getQuantityString(R.plurals.changelog_change_count, r.changeCount, r.changeCount))
            }
            return parts.joinToString(" · ")
        }

        private fun bindBadges(r: TimelineRelease) {
            badges.removeAllViews()
            val d = itemView.resources.displayMetrics.density

            fun add(
                label: Int,
                bgAttr: Int,
                fgAttr: Int,
            ) {
                val tv =
                    TextView(itemView.context).apply {
                        setText(label)
                        useTextAppearance(com.google.android.material.R.attr.textAppearanceLabelSmall)
                        setPadding((8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt())
                        ChangeRows.pill(this, color(this, bgAttr), color(this, fgAttr))
                        layoutParams =
                            LinearLayout
                                .LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply { marginEnd = (6 * d).toInt() }
                    }
                badges.addView(tv)
            }
            // Strongest first, at most two so a narrow sheet never wraps.
            val wanted = mutableListOf<Triple<Int, Int, Int>>()
            if (r.isLeftOff) wanted.add(Triple(R.string.changelog_badge_left_off, com.google.android.material.R.attr.colorSecondaryContainer, com.google.android.material.R.attr.colorOnSecondaryContainer))
            if (r.isInstalled) wanted.add(Triple(R.string.changelog_badge_installed, com.google.android.material.R.attr.colorTertiaryContainer, com.google.android.material.R.attr.colorOnTertiaryContainer))
            if (r.isPrerelease) wanted.add(Triple(R.string.changelog_badge_prerelease, com.google.android.material.R.attr.colorErrorContainer, com.google.android.material.R.attr.colorOnErrorContainer))
            if (r.isLatest) wanted.add(Triple(R.string.changelog_badge_latest, com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer))
            if (r.isNew && !r.isLatest) wanted.add(Triple(R.string.changelog_badge_new, com.google.android.material.R.attr.colorSecondaryContainer, com.google.android.material.R.attr.colorOnSecondaryContainer))
            wanted.take(2).forEach { add(it.first, it.second, it.third) }
        }

        private fun renderSections(
            r: TimelineRelease,
            expanded: Boolean,
        ) {
            sections.visibility = if (expanded) View.VISIBLE else View.GONE
            if (!expanded) return
            sections.removeAllViews()
            val inflater = LayoutInflater.from(itemView.context)
            if (r.sections.isEmpty()) {
                sections.addView(
                    TextView(itemView.context).apply {
                        setText(R.string.changelog_fallback_message)
                        setTextColor(color(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
                    },
                )
                return
            }
            r.sections.forEach { sections.addView(buildSection(inflater, r, it)) }
        }

        private fun buildSection(
            inflater: LayoutInflater,
            r: TimelineRelease,
            s: ChangeSection,
        ): View {
            val card = inflater.inflate(R.layout.item_changelog_section, sections, false) as MaterialCardView
            val ctx = card.context
            val (bgAttr, fgAttr) =
                when (s.kind) {
                    ChangeKind.FEATURE -> com.google.android.material.R.attr.colorPrimaryContainer to com.google.android.material.R.attr.colorOnPrimaryContainer
                    ChangeKind.SECURITY, ChangeKind.FIX -> com.google.android.material.R.attr.colorTertiaryContainer to com.google.android.material.R.attr.colorOnTertiaryContainer
                    ChangeKind.UI -> com.google.android.material.R.attr.colorSecondaryContainer to com.google.android.material.R.attr.colorOnSecondaryContainer
                    else -> com.google.android.material.R.attr.colorSurfaceContainerHighest to com.google.android.material.R.attr.colorOnSurfaceVariant
                }
            val bg =
                if (bgAttr == com.google.android.material.R.attr.colorSurfaceContainerHighest) {
                    // Neutral chip: one step above its card vanishes on AMOLED, so lift it with an onSurface wash.
                    ColorUtils.compositeColors(
                        ColorUtils.setAlphaComponent(color(card, com.google.android.material.R.attr.colorOnSurface), 0x24),
                        color(card, com.google.android.material.R.attr.colorSurfaceContainerHigh),
                    )
                } else {
                    color(card, bgAttr)
                }
            val fg = color(card, fgAttr)
            card.findViewById<MaterialCardView>(R.id.icon_chip).setCardBackgroundColor(bg)
            card.findViewById<ImageView>(R.id.icon).apply {
                setImageResource(s.kind.icon)
                imageTintList = ColorStateList.valueOf(fg)
            }
            card.findViewById<TextView>(R.id.title).text = s.title.ifBlank { ctx.getString(s.kind.label) }
            card.findViewById<TextView>(R.id.count).apply {
                text = s.items.size.toString()
                ChangeRows.pill(
                    this,
                    color(this, androidx.appcompat.R.attr.colorPrimary),
                    color(this, com.google.android.material.R.attr.colorOnPrimary),
                )
            }

            val key = "${r.tag}|${s.kind}"
            // A release with a single category has nothing to choose from, so don't hide it.
            val open = (sectionsOpen || r.sections.size == 1) != (key in toggledSections)
            val header = card.findViewById<View>(R.id.section_header)
            header.contentDescription = ChangeDigestView.describe(ctx, s)
            ChangeDigestView.setExpandedState(header, open)
            card.findViewById<View>(R.id.section_chevron).rotation = if (open) 180f else 0f
            header.setOnClickListener {
                HapticUtils.segmentTick(it)
                if (!toggledSections.remove(key)) toggledSections.add(key)
                ChangeRows.animateChange(itemView.parent as? View)
                renderSections(r, true)
            }
            card.findViewById<TextView>(R.id.preview).apply {
                visibility = if (open) View.GONE else View.VISIBLE
                text = s.items.take(PREVIEW_TITLES).joinToString(" · ") { ChangeSplitter.plainHeadline(it) }
            }
            val itemsBox = card.findViewById<LinearLayout>(R.id.items)
            itemsBox.visibility = if (open) View.VISIBLE else View.GONE
            if (!open) return card

            val long = s.items.size > PREVIEW_LIMIT
            val showAll = !long || key in fullSections
            val shown = if (showAll) s.items else s.items.take(PREVIEW_SIZE)
            shown.forEach { text ->
                itemsBox.addView(
                    ChangeRows.build(
                        inflater = inflater,
                        parent = itemsBox,
                        key = "${r.tag}|${text.hashCode()}",
                        text = text,
                        dotColor = fg,
                        openChanges = openChanges,
                        onLink = onLink,
                        animateRoot = { itemView.parent as? View },
                    ),
                )
            }
            val expander = card.findViewById<TextView>(R.id.expander)
            if (long) {
                expander.visibility = View.VISIBLE
                expander.text =
                    if (showAll) {
                        ctx.getString(R.string.changelog_show_less)
                    } else {
                        ctx.getString(R.string.changelog_show_more, s.items.size - PREVIEW_SIZE)
                    }
                expander.setOnClickListener {
                    HapticUtils.segmentTick(it)
                    if (!fullSections.remove(key)) fullSections.add(key)
                    ChangeRows.animateChange(itemView.parent as? View)
                    renderSections(r, true)
                }
            }
            return card
        }
    }

    // ---- Footer (shimmer / retry) -----------------------------------------------------------

    inner class FooterHolder(
        v: View,
    ) : RecyclerView.ViewHolder(v) {
        private val shimmer = v.findViewById<View>(R.id.shimmer)
        private val retry = v.findViewById<MaterialButton>(R.id.retry)
        private var anim: ValueAnimator? = null

        fun stop() {
            anim?.cancel()
            anim = null
        }

        fun bind(failed: Boolean) {
            stop()
            shimmer.visibility = if (failed) View.GONE else View.VISIBLE
            retry.visibility = if (failed) View.VISIBLE else View.GONE
            retry.setOnClickListener {
                HapticUtils.tap(it)
                onRetryOlder()
            }
            if (failed) return
            val base = color(itemView, com.google.android.material.R.attr.colorSurfaceContainerHighest)
            listOf(R.id.bar1, R.id.bar2, R.id.bar3).forEach { id ->
                itemView.findViewById<View>(id).background =
                    GradientDrawable().apply {
                        cornerRadius = 12f * itemView.resources.displayMetrics.density
                        setColor(base)
                    }
            }
            if (ShizukuSettings.isExpressiveAnimationsEnabled()) {
                anim =
                    ValueAnimator.ofFloat(0.45f, 1f).apply {
                        duration = 900
                        repeatMode = ValueAnimator.REVERSE
                        repeatCount = ValueAnimator.INFINITE
                        addUpdateListener { shimmer.alpha = it.animatedValue as Float }
                        start()
                    }
            }
        }
    }

    companion object {
        // Headline rows are short, so a section can show more of them before "Show more".
        private const val PREVIEW_LIMIT = 9
        private const val PREVIEW_SIZE = 8

        /** Headlines hinted at under a closed section's title; the line is cut to fit anyway. */
        private const val PREVIEW_TITLES = 3
        private const val RELATIVE_DAYS = 6

        private val iso =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        /** "2 days ago" for recent releases, a locale date otherwise; null when there is no date. */
        fun relativeDate(date: String): String? {
            if (date.isBlank()) return null
            val millis = synchronized(iso) { runCatching { iso.parse(date)?.time }.getOrNull() } ?: return null
            val age = System.currentTimeMillis() - millis
            return if (age in 0..(RELATIVE_DAYS * DateUtils.DAY_IN_MILLIS)) {
                DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            } else {
                UpdateChecker.formatPublishedDate(date).takeIf { it.isNotBlank() } ?: date
            }
        }
    }
}
