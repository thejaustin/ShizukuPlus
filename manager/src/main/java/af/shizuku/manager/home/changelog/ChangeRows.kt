package af.shizuku.manager.home.changelog

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.settings.SettingsSearchEngine
import af.shizuku.manager.utils.HapticUtils
import af.shizuku.manager.utils.MotionUtils
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.core.graphics.ColorUtils
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import com.google.android.material.color.MaterialColors

/** Views and colours shared by the timeline, the digest and the update popup. */
object ChangeRows {
    private const val DETAIL_LINES = 2
    private const val HEADLINE_LINES = 3
    private const val LABEL_ICON_SCALE = 1.15f
    private const val BUTTON_ICON_SCALE = 1.2f

    fun color(
        view: View,
        @AttrRes attr: Int,
    ) = MaterialColors.getColor(view, attr)

    fun pill(
        view: TextView,
        bg: Int,
        fg: Int,
    ) {
        view.background =
            GradientDrawable().apply {
                cornerRadius = 100f * view.resources.displayMetrics.density
                setColor(bg)
            }
        view.setTextColor(fg)
    }

    /**
     * "New · Security · Experimental", each with its icon. Hidden when there's nothing to say.
     *
     * @param except the category the reader is already looking at
     * @param iconShown an icon already next to the change, not worth repeating
     */
    fun bindLabels(
        view: TextView,
        change: Change,
        except: ChangeKind?,
        color: Int,
        iconShown: Int = 0,
    ) {
        val ctx = view.context
        val labels =
            ChangeKind
                .values()
                .filter { it in change.kinds && it != except && it != ChangeKind.OTHER }
                .map { it.icon to ctx.getString(it.tag) }
                .toMutableList()
        if (change.isExperimental) labels.add(R.drawable.ic_science_24 to ctx.getString(R.string.changelog_tag_experimental))
        view.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
        if (labels.isEmpty()) return
        view.setTextColor(color)
        val size = (view.textSize * LABEL_ICON_SCALE).toInt()
        val out = android.text.SpannableStringBuilder()
        labels.forEach { (icon, name) ->
            if (out.isNotEmpty()) out.append("  ·  ")
            val drawable =
                if (icon == iconShown) {
                    null
                } else {
                    androidx.core.content.ContextCompat
                        .getDrawable(ctx, icon)
                }
            drawable?.mutate()?.let {
                it.setBounds(0, 0, size, size)
                it.setTint(color)
                out.append(" ", android.text.style.ImageSpan(it, android.text.style.DynamicDrawableSpan.ALIGN_CENTER), 0)
                out.append("\u00A0")
            }
            out.append(name.replace(' ', '\u00A0'))
        }
        view.text = out
        view.contentDescription = labels.joinToString(", ") { it.second }
    }

    /** Shows "Try it" when this app has the setting and the reader can reach it. */
    fun bindTry(
        button: TextView,
        change: Change,
        onColor: Int?,
        onTry: ((String) -> Unit)?,
    ) {
        val key = change.settingKey
        val canTry = key != null && onTry != null && SettingsSearchEngine.isReachable(button.context, key)
        button.visibility = if (canTry) View.VISIBLE else View.GONE
        if (!canTry) return
        if (onColor != null) button.setTextColor(onColor)
        button.compoundDrawablesRelative[2]?.let {
            val size = (button.textSize * BUTTON_ICON_SCALE).toInt()
            it.setBounds(0, 0, size, size)
            button.setCompoundDrawablesRelative(null, null, it, null)
        }
        androidx.core.widget.TextViewCompat
            .setCompoundDrawableTintList(button, button.textColors)
        button.contentDescription = button.context.getString(R.string.changelog_try_it_description, change.plainHeadline)
        button.setOnClickListener {
            HapticUtils.tap(it)
            onTry!!(key!!)
        }
    }

    /** Fills the "v1 → v2" row of view_version_path.xml; without [from] only the target shows. */
    fun bindVersionPath(
        root: View,
        from: String?,
        to: String,
    ) {
        val fromView = root.findViewById<TextView>(R.id.from_pill)
        val toView = root.findViewById<TextView>(R.id.to_pill)
        val shown = if (from != null) View.VISIBLE else View.GONE
        fromView.visibility = shown
        root.findViewById<View>(R.id.arrow).visibility = shown
        fromView.text = from
        toView.text = to
        pill(
            fromView,
            ColorUtils.setAlphaComponent(color(root, com.google.android.material.R.attr.colorSurface), 0xB0),
            color(root, com.google.android.material.R.attr.colorOnSurface),
        )
        pill(
            toView,
            color(root, androidx.appcompat.R.attr.colorPrimary),
            color(root, com.google.android.material.R.attr.colorOnPrimary),
        )
    }

    /**
     * Animates the next layout change around [view], unless expressive animations are off.
     * Rows make room while the new text fades in, all at once. AutoTransition does it in three
     * steps (fade out, resize, fade in), which reads as a stutter when tapping through topics.
     */
    fun animateChange(view: View?) {
        if (!ShizukuSettings.isExpressiveAnimationsEnabled()) return
        (view as? ViewGroup)?.let {
            TransitionManager.beginDelayedTransition(
                it,
                TransitionSet()
                    .setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .addTransition(ChangeBounds())
                    .addTransition(Fade(Fade.IN))
                    .addTransition(Fade(Fade.OUT).setDuration(ShizukuSettings.scaledAnimationDuration(100)))
                    .setInterpolator(MotionUtils.EMPHASIZED_DECELERATE)
                    .setDuration(ShizukuSettings.scaledAnimationDuration(350)),
            )
        }
    }

    /**
     * One change as a scannable row: the headline always shows; the longer detail is two lines until
     * the row is tapped. A change with no bold lead is the headline itself, clamped to three lines.
     *
     * @param shownAs the category this list is for; the row names only what else the change is
     * @param onTry opens a setting by its key, or null to leave the "Try it" button out
     * @param openChanges keys of the rows that are fully open; updated when a row is tapped
     * @param onColor text colour when the row sits on a coloured card, or null for a surface
     * @param compact only the headline and one line until tapped, for the longer lists inside a topic
     */
    fun build(
        inflater: LayoutInflater,
        parent: ViewGroup,
        key: String,
        change: Change,
        shownAs: ChangeKind,
        dotColor: Int,
        openChanges: MutableSet<String>,
        onLink: (String) -> Unit,
        onTry: ((String) -> Unit)?,
        onColor: Int? = null,
        compact: Boolean = false,
        animateRoot: () -> View?,
    ): View {
        val row = inflater.inflate(R.layout.item_changelog_change, parent, false)
        val density = row.resources.displayMetrics.density
        val chipColor = ColorUtils.setAlphaComponent(dotColor, 0x22)
        row.findViewById<View>(R.id.dot).background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        val split = SplitChange(change.headline, change.detail)
        bindLabels(row.findViewById(R.id.labels), change, except = shownAs, color = onColor ?: color(row, com.google.android.material.R.attr.colorOnSurfaceVariant))
        bindTry(row.findViewById(R.id.try_it), change, onColor, onTry)
        val headline = row.findViewById<TextView>(R.id.text)
        val detail = row.findViewById<TextView>(R.id.detail)
        val more = row.findViewById<TextView>(R.id.more)
        if (onColor != null) listOf(headline, detail, more).forEach { it.setTextColor(onColor) }
        headline.text = InlineFormatter.format(split.headline, chipColor, density, onLink)
        headline.movementMethod = linksOnly
        val hasDetail = split.detail != null
        if (hasDetail) {
            headline.setTypeface(headline.typeface, Typeface.BOLD)
            detail.visibility = View.VISIBLE
            detail.text = InlineFormatter.format(split.detail!!, chipColor, density, onLink)
            detail.movementMethod = linksOnly
        }
        // linksOnly lets taps that miss a link fall through to the row; the movement method
        // also marks the view clickable, which would swallow them again.
        headline.isClickable = false
        headline.isFocusable = false
        detail.isClickable = false
        detail.isFocusable = false
        val target = if (hasDetail) detail else headline
        val collapsedLines =
            when {
                !hasDetail -> HEADLINE_LINES
                compact -> 1
                else -> DETAIL_LINES
            }

        // "Read more" only shows when the text is actually cut off, so a short note has no
        // dead control; once open, "Show less" stays so the row can be closed again.
        fun updateMore(open: Boolean) {
            if (open) {
                more.text = more.context.getString(R.string.changelog_show_less)
                more.visibility = View.VISIBLE
                return
            }
            if (compact) {
                // The cut-off line is hint enough; a button under each of forty rows is not a list to scan.
                more.visibility = View.GONE
                return
            }
            target.post {
                val layout = target.layout
                val cut =
                    layout != null &&
                        layout.lineCount > 0 &&
                        (layout.lineCount > collapsedLines || layout.getEllipsisCount(layout.lineCount - 1) > 0)
                more.text = more.context.getString(R.string.changelog_read_more)
                more.visibility = if (cut) View.VISIBLE else View.GONE
            }
        }

        fun apply(open: Boolean) {
            target.maxLines = if (open) Int.MAX_VALUE else collapsedLines
            target.ellipsize = if (open) null else TextUtils.TruncateAt.END
            // setMaxLines alone keeps the old layout, so no ellipsis drew and the cut was invisible.
            target.text = target.text
            target.isClickable = false
            target.isFocusable = false
            updateMore(open)
        }
        apply(key in openChanges)
        val ripple = TypedValue()
        if (row.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            row.setBackgroundResource(ripple.resourceId)
        }
        row.setOnClickListener {
            HapticUtils.segmentTick(it)
            val open = if (openChanges.remove(key)) false else openChanges.add(key)
            animateChange(animateRoot())
            apply(open)
        }
        return row
    }

    /** Opens links but returns false for any other touch, so the row behind the text gets the tap. */
    private val linksOnly =
        object : LinkMovementMethod() {
            override fun onTouchEvent(
                widget: TextView,
                buffer: android.text.Spannable,
                event: android.view.MotionEvent,
            ): Boolean {
                val layout = widget.layout ?: return false
                val x = (event.x - widget.totalPaddingLeft + widget.scrollX).toInt()
                val y = (event.y - widget.totalPaddingTop + widget.scrollY).toInt()
                val off = layout.getOffsetForHorizontal(layout.getLineForVertical(y), x.toFloat())
                if (buffer.getSpans(off, off, android.text.style.ClickableSpan::class.java).isEmpty()) return false
                return super.onTouchEvent(widget, buffer, event)
            }
        }
}
