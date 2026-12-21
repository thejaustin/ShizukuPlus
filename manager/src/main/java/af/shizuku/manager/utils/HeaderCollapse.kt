package af.shizuku.manager.utils

/**
 * Fraction -> alpha / offset for the one-handed header's big title (Design themes only).
 *
 * [fraction] is the raw collapse, 0 expanded and 1 collapsed. The big title is gone by 55%, the
 * small toolbar title fades in over the last 25%, so the two never overlap strongly.
 */
object HeaderCollapse {
    const val BIG_TITLE_GONE_AT = 0.55f
    const val SMALL_TITLE_FROM = 0.75f
    const val PARALLAX = 0.5f

    fun bigTitleAlpha(fraction: Float): Float = (1f - fraction / BIG_TITLE_GONE_AT).coerceIn(0f, 1f)

    fun smallTitleAlpha(fraction: Float): Float = ((fraction - SMALL_TITLE_FROM) / (1f - SMALL_TITLE_FROM)).coerceIn(0f, 1f)

    /**
     * The big title's translation for a header offset ([heightOffset] <= 0, in px): it follows the
     * collapse at [PARALLAX] of the content's speed. Reduced motion (animations off) holds it still
     * and leaves only the crossfade.
     */
    fun bigTitleTranslationY(
        heightOffset: Float,
        reducedMotion: Boolean,
    ): Float = if (reducedMotion) 0f else heightOffset * PARALLAX
}
