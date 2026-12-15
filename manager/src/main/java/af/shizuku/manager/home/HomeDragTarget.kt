package af.shizuku.manager.home

import kotlin.math.abs

/**
 * Where a held card goes in Home's one-column list: the gap opens in whichever slot the card would
 * land nearest to. Moving up past a card it lands at that card's top; moving down it lands with
 * its bottom where that card's bottom is, which holds however many cards it passes.
 *
 * The old rule swapped once the held card's center crossed the other's, so two cards of the same
 * height only traded places when one covered the other. Nearest-slot swaps about half way, and as
 * the slots after a swap give the same answer for the same position, a still finger can't make a
 * tall and a short card trade places back and forth.
 */
internal object HomeDragTarget {
    /**
     * Returns the index in [targetTops]/[targetBottoms] of the card to swap with, or -1 to stay.
     * [heldTop] is where the held card is drawn, [slotTop] where it's laid out. A new slot has to
     * be nearer than the current one by [band] pixels, so a finger resting on the boundary doesn't
     * flicker between the two.
     */
    fun choose(
        heldTop: Int,
        slotTop: Int,
        heldHeight: Int,
        targetTops: IntArray,
        targetBottoms: IntArray,
        band: Int,
    ): Int {
        var best = -1
        var bestDistance = abs(heldTop - slotTop) - band
        for (i in targetTops.indices) {
            val landing = if (targetTops[i] < slotTop) targetTops[i] else targetBottoms[i] - heldHeight
            val distance = abs(heldTop - landing)
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
            }
        }
        return best
    }
}
