package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.useTextAppearance
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
 * A [ReleaseDigest] at a glance: a row of category buttons with their number of changes, above the
 * few biggest changes. Those can be read without opening anything; a tap only shows the end of a
 * text longer than [DETAIL_LINES] lines. The buttons hold everything else: tapping one swaps the
 * highlights for that category's changes, tapping it again brings the highlights back.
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
            onTry: ((String) -> Unit)?,
        ) {
            removeAllViews()
            if (digest.groups.none { it.kind == state.openKind }) state.openKind = null
            val rebind = { bind(digest, state, onColoredCard, onLink, onTry) }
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
                    orientation = VERTICAL
                    setPadding(0, (TILES_TOP * density).toInt(), 0, 0)
                }
            digest.groups.chunked(tilesPerRow(digest.groups.size)).forEach { groups ->
                val row = LinearLayout(context)
                groups.forEach { row.addView(buildTile(row, it, state, onColoredCard, rebind)) }
                tiles.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            addView(tiles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val open = digest.groups.firstOrNull { it.kind == state.openKind }
            if (open != null) {
                addChanges(open, state, onColoredCard, textColor, onLink, onTry, rebind)
            } else {
                addHighlights(digest, state, textColor, onLink, onTry, rebind)
            }
        }

        /** Every tile has its name under it, so a full row holds four, or three with large text. */
        private fun tilesPerRow(count: Int): Int {
            val max = if (resources.configuration.fontScale > LARGE_TEXT) 3 else 4
            return if (count <= max) count else minOf(max, (count + 1) / 2)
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
            val fg = if (selected) onPrimary else restingFg
            tile.findViewById<ImageView>(R.id.icon).apply {
                setImageResource(group.kind.icon)
                imageTintList = ColorStateList.valueOf(fg)
            }
            tile.findViewById<TextView>(R.id.count).apply {
                text = group.items.size.toString()
                setTextColor(fg)
            }
            tile.findViewById<TextView>(R.id.title).apply {
                setText(group.kind.label)
                setTextColor(fg)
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
            onTry: ((String) -> Unit)?,
            rebind: () -> Unit,
        ) {
            digest.highlights.forEachIndexed { i, h ->
                val row = inflater.inflate(R.layout.item_changelog_highlight, this, false)
                val open = h.headline in state.openHighlights
                row.background = rowBackground(textColor, isFirst = i == 0, isLast = i == digest.highlights.lastIndex)
                row.findViewById<MaterialCardView>(R.id.icon_chip).setCardBackgroundColor(ColorUtils.setAlphaComponent(textColor, 0x26))
                row.findViewById<ImageView>(R.id.icon).apply {
                    setImageResource(h.icon)
                    imageTintList = ColorStateList.valueOf(textColor)
                }
                row.findViewById<TextView>(R.id.text).apply {
                    text = h.headline
                    setTextColor(textColor)
                }
                // Being new is what most highlights are, so that alone isn't worth a line.
                val plain = ChangeKind.FEATURE.takeIf { h.change.kinds.size == 1 }
                ChangeRows.bindLabels(row.findViewById(R.id.labels), h.change, except = plain, color = textColor, iconShown = h.icon)
                ChangeRows.bindTry(row.findViewById(R.id.try_it), h.change, textColor, onTry)
                val body = h.detail
                if (body != null) {
                    row.findViewById<TextView>(R.id.detail).apply {
                        val chipColor = ColorUtils.setAlphaComponent(textColor, 0x22)
                        text = InlineFormatter.format(body, chipColor, density, onLink)
                        setTextColor(textColor)
                        maxLines = if (open) Int.MAX_VALUE else DETAIL_LINES
                        visibility = View.VISIBLE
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

        /** One panel cut into rows: big outer corners, small inner ones, like a grouped Material list. */
        private fun rowBackground(
            textColor: Int,
            isFirst: Boolean,
            isLast: Boolean,
        ): RippleDrawable {
            val top = (if (isFirst) 16f else 4f) * density
            val bottom = (if (isLast) 16f else 4f) * density
            val radii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)

            fun shape(color: Int) =
                GradientDrawable().apply {
                    cornerRadii = radii
                    setColor(color)
                }
            return RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(textColor, 0x1F)),
                shape(ColorUtils.setAlphaComponent(textColor, 0x14)),
                shape(android.graphics.Color.WHITE),
            )
        }

        private fun addChanges(
            group: ChangeSection,
            state: State,
            onColoredCard: Boolean,
            textColor: Int,
            onLink: (String) -> Unit,
            onTry: ((String) -> Unit)?,
            rebind: () -> Unit,
        ) {
            val hidden = if (group.items.size > PREVIEW_SIZE + 1) group.items.size - PREVIEW_SIZE else 0
            val full = hidden == 0 || group.kind in state.fullKinds
            val items = if (full) group.items else group.items.take(PREVIEW_SIZE)
            items.forEach { change ->
                val row =
                    ChangeRows.build(
                        inflater = inflater,
                        parent = this,
                        key = "${group.kind}|${change.text.hashCode()}",
                        change = change,
                        shownAs = group.kind,
                        dotColor = textColor,
                        openChanges = state.openChanges,
                        onLink = onLink,
                        onTry = onTry,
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
            private const val DETAIL_LINES = 2

            private const val LARGE_TEXT = 1.25f
            private const val TILES_TOP = 8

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
