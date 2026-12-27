package af.shizuku.manager.settings

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.widget.TextView

/**
 * Adds (label, background, text colour) pills after a row's title. Every labelled row uses this one, so
 * PLUS, ROOT and the rest always look the same.
 */
internal fun TextView.appendBadges(badges: List<Triple<String, Int, Int>>) {
    val spannable = SpannableStringBuilder(text)
    // labelSmall's 11sp floor, in sp so it follows the system font size
    val textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    for ((label, background, foreground) in badges) {
        spannable.append("  ")
        val start = spannable.length
        // The span draws the whole pill (BackgroundColorSpan can only paint a square). TalkBack reads the text under it.
        spannable.append(label)
        spannable.setSpan(
            InlineBadgeSpan(label, background, foreground, resources.displayMetrics.density, textSize),
            start,
            spannable.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    text = spannable
}

/** Draws a pill-shaped badge inline with the preference title. Replaces the stacked
 * BackgroundColorSpan+RelativeSizeSpan approach that caused asymmetric top/bottom padding
 * because BackgroundColorSpan draws at the full line's ascent/descent, not the scaled text's. */
private class InlineBadgeSpan(
    private val label: String,
    private val bgColor: Int,
    private val fgColor: Int,
    private val density: Float,
    private val textSizePx: Float,
) : ReplacementSpan() {
    private val paddingH = 5f * density
    private val paddingV = 2f * density
    private val cornerRadius = 4f * density

    private fun styledPaint(base: Paint) =
        Paint(base).apply {
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val p = styledPaint(paint)
        if (fm != null) {
            val pfm = p.fontMetricsInt
            // Adjust font metrics so the line height accommodates the badge height
            val halfHeight = ((textSizePx + paddingV * 2) / 2).toInt()
            fm.ascent = minOf(fm.ascent, -halfHeight)
            fm.descent = maxOf(fm.descent, halfHeight)
            fm.top = minOf(fm.top, pfm.top)
            fm.bottom = maxOf(fm.bottom, pfm.bottom)
        }
        return (p.measureText(label) + paddingH * 2).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val p = styledPaint(paint)
        val w = p.measureText(label) + paddingH * 2
        val badgeH = textSizePx + paddingV * 2
        val centerY = (top + bottom) / 2f
        val rect = RectF(x, centerY - badgeH / 2, x + w, centerY + badgeH / 2)
        p.color = bgColor
        p.style = Paint.Style.FILL
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, p)
        p.color = fgColor
        p.style = Paint.Style.FILL
        // Baseline: center text vertically inside the pill
        val textBaseline = rect.top + paddingV + textSizePx - p.fontMetrics.descent / 2
        canvas.drawText(label, x + paddingH, textBaseline, p)
    }
}
