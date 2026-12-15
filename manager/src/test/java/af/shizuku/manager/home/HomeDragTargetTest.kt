package af.shizuku.manager.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Home's one-column card list: which card a held card trades places with, and when. */
class HomeDragTargetTest {
    /** Cards stacked from y = 0 with [GAP] between them; [heights] in list order. */
    private class Column(
        heights: List<Int>,
    ) {
        val tops = IntArray(heights.size)
        val bottoms = IntArray(heights.size)

        init {
            var y = 0
            heights.forEachIndexed { i, h ->
                tops[i] = y
                bottoms[i] = y + h
                y += h + GAP
            }
        }

        /** The card [held] trades with when drawn at [heldTop], as a list index, or -1. */
        fun target(
            held: Int,
            heldTop: Int,
        ): Int {
            val others = tops.indices.filter { it != held }
            val i =
                HomeDragTarget.choose(
                    heldTop,
                    tops[held],
                    bottoms[held] - tops[held],
                    others.map { tops[it] }.toIntArray(),
                    others.map { bottoms[it] }.toIntArray(),
                    BAND,
                )
            return if (i < 0) -1 else others[i]
        }
    }

    private fun moved(
        heights: List<Int>,
        from: Int,
        to: Int,
    ) = heights.toMutableList().apply { add(to, removeAt(from)) }

    @Test
    fun `same-height cards swap about half way, not once covered`() {
        val c = Column(listOf(300, 300))
        // Card 1 starts at 330 and moves up over card 0 (0..300).
        assertEquals(-1, c.target(1, 330 - 120))
        assertEquals(0, c.target(1, 330 - 200))
        // The old center rule waited until the held card was fully over card 0.
        assertEquals(0, c.target(1, 10))
    }

    @Test
    fun `moving down swaps about half way too`() {
        val c = Column(listOf(300, 300))
        assertEquals(-1, c.target(0, 120))
        assertEquals(1, c.target(0, 200))
    }

    @Test
    fun `nothing changes while the card is still in its own slot`() {
        val c = Column(listOf(300, 870, 300))
        assertEquals(-1, c.target(1, c.tops[1]))
        assertEquals(-1, c.target(1, c.tops[1] - 40))
        assertEquals(-1, c.target(1, c.tops[1] + 40))
    }

    @Test
    fun `short card dragged up past a tall one swaps, and stays swapped under a still finger`() {
        val heights = listOf(870, 300)
        val before = Column(heights)
        val swapAt = (before.tops[1] downTo 0).first { before.target(1, it) == 0 }
        // After the swap the list is re-laid out; at the same position nothing trades back.
        val after = Column(moved(heights, 1, 0))
        assertEquals(-1, after.target(0, swapAt))
        assertEquals(-1, after.target(0, swapAt + BAND / 2))
    }

    @Test
    fun `short card dragged down past a tall one doesn't trade back`() {
        val heights = listOf(300, 870)
        val before = Column(heights)
        val swapAt = (before.tops[0]..before.bottoms[1]).first { before.target(0, it) == 1 }
        val after = Column(moved(heights, 0, 1))
        assertEquals(-1, after.target(1, swapAt))
        assertEquals(-1, after.target(1, swapAt - BAND / 2))
    }

    @Test
    fun `tall card past a short one, both directions, doesn't trade back`() {
        for ((heights, held, other) in listOf(Triple(listOf(300, 870), 1, 0), Triple(listOf(870, 300), 0, 1))) {
            val before = Column(heights)
            val range = if (other < held) (before.tops[held] downTo -900) else (before.tops[held]..before.bottoms[other] + 900)
            val swapAt = range.first { before.target(held, it) == other }
            val after = Column(moved(heights, held, other))
            assertEquals(-1, after.target(other, swapAt), "heights $heights")
        }
    }

    @Test
    fun `a fast drag across several cards lands in the nearest slot`() {
        val c = Column(listOf(300, 300, 300, 300))
        // Card 3 jumps straight to the top: it goes past all three, to slot 0.
        assertEquals(0, c.target(3, 5))
        // Two slots up.
        assertEquals(1, c.target(3, c.tops[1] + 10))
        // Card 0 thrown down to the bottom.
        assertEquals(3, c.target(0, c.tops[3] - 5))
    }

    @Test
    fun `a finger resting on the boundary doesn't flicker`() {
        val c = Column(listOf(300, 300))
        val boundary = (c.tops[1] + c.tops[0]) / 2
        // Inside the dead band either side of the halfway point, nothing swaps.
        assertEquals(-1, c.target(1, boundary + BAND / 2 - 1))
        assertEquals(-1, c.target(1, boundary))
    }

    private companion object {
        const val GAP = 30
        const val BAND = 24
    }
}
