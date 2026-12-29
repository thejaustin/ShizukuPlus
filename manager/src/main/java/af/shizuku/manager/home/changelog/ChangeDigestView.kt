package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.useTextAppearance
import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.google.android.material.card.MaterialCardView

/**
 * A [ReleaseDigest] at a glance: one icon per category with its number of changes on the corner,
 * like a home screen badge, above the few biggest changes as one-line rows that open on a tap. The
 * icons hold everything else, so the summary stays short. Tapping an icon swaps the highlights
 * for that category's changes; tapping it again brings the highlights back.
 */
class ChangeDigestView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        /** What the reader opened, kept by the owner so scrolling or a refresh doesn't close it. */
        class State {
            var openKind: ChangeKind? = null
            val openHighlights = mutableSetOf<String>()
            val fullKinds = mutableSetOf<ChangeKind>()
            val openChanges = mutableSetOf<String>()
        }

        private val inflater = LayoutInflater.from(context)
        private val density = resources.displayMetrics.density

        init {
            orientation = VERTICAL
        }

        /** @param onColoredCard true on the primary-container summary card, false on a dialog surface */
        fun bind(
            digest: ReleaseDigest,
            state: State,
            onColoredCard: Boolean,
            onLink: (String) -> Unit,
        ) {
            removeAllViews()
            if (digest.groups.none { it.kind == state.openKind }) state.openKind = null
            val rebind = { bind(digest, state, onColoredCard, onLink) }
            val textColor =
                ChangeRows.color(
                    this,
                    if (onColoredCard) {
                        com.google.android.material.R.attr.colorOnPrimaryContainer
                    } else {
                        com.google.android.material.R.attr.colorOnSurface
                    },
                )

            val tiles =
                LinearLayout(context).apply {
                    // The badges hang over the icon corners.
                    clipChildren = false
                    clipToPadding = false
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            digest.groups.forEach { tiles.addView(buildTile(tiles, it, state, onColoredCard, textColor, rebind)) }
            addView(tiles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val open = digest.groups.firstOrNull { it.kind == state.openKind }
            if (open != null) {
                addChanges(open, state, onColoredCard, textColor, onLink, rebind)
            } else {
                addHighlights(digest, state, textColor, onLink, rebind)
            }
        }

        private fun animated(change: () -> Unit) {
            ChangeRows.animateChange(animationRoot())
            change()
        }

        /** The nearest list or scroller, so everything around the digest moves with it. */
        private fun animationRoot(): View {
            var p = parent
            while (p is View) {
                if (p is androidx.recyclerview.widget.RecyclerView || p is androidx.core.widget.NestedScrollView) return p
                p = p.parent
            }
            return this
        }

        private fun buildTile(
            parent: ViewGroup,
            group: ChangeSection,
            state: State,
            onColoredCard: Boolean,
            textColor: Int,
            rebind: () -> Unit,
        ): View {
            val tile = inflater.inflate(R.layout.item_changelog_tile, parent, false)
            val selected = group.kind == state.openKind
            val primary = ChangeRows.color(this, androidx.appcompat.R.attr.colorPrimary)
            val onPrimary = ChangeRows.color(this, com.google.android.material.R.attr.colorOnPrimary)
            val restingBg =
                ChangeRows.color(
                    this,
                    if (onColoredCard) {
                        com.google.android.material.R.attr.colorSurface
                    } else {
                        com.google.android.material.R.attr.colorSecondaryContainer
                    },
                )
            val restingFg =
                ChangeRows.color(
                    this,
                    if (onColoredCard) {
                        com.google.android.material.R.attr.colorOnSurface
                    } else {
                        com.google.android.material.R.attr.colorOnSecondaryContainer
                    },
                )
            tile.findViewById<MaterialCardView>(R.id.icon_chip).setCardBackgroundColor(if (selected) primary else restingBg)
            tile.findViewById<ImageView>(R.id.icon).apply {
                setImageResource(group.kind.icon)
                imageTintList = ColorStateList.valueOf(if (selected) onPrimary else restingFg)
            }
            tile.findViewById<TextView>(R.id.count).apply {
                text = group.items.size.toString()
                ChangeRows.pill(
                    this,
                    ChangeRows.color(this, com.google.android.material.R.attr.colorTertiary),
                    ChangeRows.color(this, com.google.android.material.R.attr.colorOnTertiary),
                )
            }
            tile.findViewById<TextView>(R.id.title).apply {
                setText(group.kind.label)
                setTextColor(textColor)
            }
            tile.contentDescription = describe(context, group)
            setExpandedState(tile, selected)
            tile.setOnClickListener {
                HapticUtils.segmentTick(it)
                animated {
                    state.openKind = if (selected) null else group.kind
                    rebind()
                }
            }
            return tile
        }

        private fun addHighlights(
            digest: ReleaseDigest,
            state: State,
            textColor: Int,
            onLink: (String) -> Unit,
            rebind: () -> Unit,
        ) {
            digest.highlights.forEach { h ->
                val row = inflater.inflate(R.layout.item_changelog_highlight, this, false)
                val open = h.headline in state.openHighlights
                row.findViewById<ImageView>(R.id.icon).apply {
                    setImageResource(h.kind.icon)
                    imageTintList = ColorStateList.valueOf(textColor)
                }
                row.findViewById<TextView>(R.id.text).apply {
                    text = h.headline
                    maxLines = if (open) Int.MAX_VALUE else 1
                    setTextColor(textColor)
                }
                val body = h.detail
                if (body != null) {
                    row.findViewById<ImageView>(R.id.chevron).apply {
                        imageTintList = ColorStateList.valueOf(textColor)
                        rotation = if (open) 180f else 0f
                        visibility = View.VISIBLE
                    }
                    row.findViewById<TextView>(R.id.detail).apply {
                        val chipColor = ColorUtils.setAlphaComponent(textColor, 0x22)
                        text = InlineFormatter.format(body, chipColor, density, onLink)
                        setTextColor(textColor)
                        visibility = if (open) View.VISIBLE else View.GONE
                    }
                    setExpandedState(row, open)
                    row.setOnClickListener {
                        HapticUtils.segmentTick(it)
                        animated {
                            if (!state.openHighlights.remove(h.headline)) state.openHighlights.add(h.headline)
                            rebind()
                        }
                    }
                }
                addView(row)
            }
        }

        private fun addChanges(
            group: ChangeSection,
            state: State,
            onColoredCard: Boolean,
            textColor: Int,
            onLink: (String) -> Unit,
            rebind: () -> Unit,
        ) {
            val hidden = if (group.items.size > PREVIEW_SIZE + 1) group.items.size - PREVIEW_SIZE else 0
            val full = hidden == 0 || group.kind in state.fullKinds
            val items = if (full) group.items else group.items.take(PREVIEW_SIZE)
            items.forEach { text ->
                val row =
                    ChangeRows.build(
                        inflater = inflater,
                        parent = this,
                        key = "${group.kind}|${text.hashCode()}",
                        text = text,
                        dotColor = textColor,
                        openChanges = state.openChanges,
                        onLink = onLink,
                        onColor = textColor.takeIf { onColoredCard },
                        animateRoot = ::animationRoot,
                    )
                row.setPadding(0, row.paddingTop, 0, row.paddingBottom)
                addView(row)
            }
            if (hidden > 0) {
                addExpander(full, hidden, textColor) {
                    if (!state.fullKinds.remove(group.kind)) state.fullKinds.add(group.kind)
                    rebind()
                }
            }
        }

        private fun addExpander(
            open: Boolean,
            hidden: Int,
            textColor: Int,
            toggle: () -> Unit,
        ) {
            addView(
                TextView(context).apply {
                    text =
                        if (open) {
                            context.getString(R.string.changelog_show_less)
                        } else {
                            context.getString(R.string.changelog_show_more, hidden)
                        }
                    useTextAppearance(com.google.android.material.R.attr.textAppearanceLabelLarge)
                    setTextColor(textColor)
                    minHeight = (48 * density).toInt()
                    gravity = Gravity.CENTER_VERTICAL
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setOnClickListener {
                        HapticUtils.segmentTick(it)
                        animated(toggle)
                    }
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        }

        companion object {
            private const val PREVIEW_SIZE = 8

            /** "Fixes, 15 changes" for TalkBack, which can't see that the badge belongs to the icon. */
            fun describe(
                context: Context,
                group: ChangeSection,
            ): String {
                val count = group.items.size
                return context.getString(group.kind.label) + ", " +
                    context.resources.getQuantityString(R.plurals.changelog_change_count, count, count)
            }

            fun setExpandedState(
                view: View,
                expanded: Boolean,
            ) = ViewCompat.setStateDescription(
                view,
                view.context.getString(if (expanded) R.string.accessibility_state_expanded else R.string.accessibility_state_collapsed),
            )
        }
    }
