package af.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderCollapseTest {
    @Test
    fun bigTitleFadesOutByHalfway() {
        assertEquals(1f, HeaderCollapse.bigTitleAlpha(0f), 0f)
        assertEquals(0f, HeaderCollapse.bigTitleAlpha(0.55f), 0f)
        assertEquals(0f, HeaderCollapse.bigTitleAlpha(1f), 0f)
        assertTrue(HeaderCollapse.bigTitleAlpha(0.2f) in 0f..1f)
    }

    @Test
    fun bigTitleAlphaIsMonotonicAndClamped() {
        var last = 1f
        for (i in 0..20) {
            val a = HeaderCollapse.bigTitleAlpha(i / 20f)
            assertTrue(a <= last)
            last = a
        }
        assertEquals(1f, HeaderCollapse.bigTitleAlpha(-0.3f), 0f)
    }

    @Test
    fun smallTitleOnlyNearFullCollapse() {
        assertEquals(0f, HeaderCollapse.smallTitleAlpha(0f), 0f)
        assertEquals(0f, HeaderCollapse.smallTitleAlpha(0.75f), 0f)
        assertEquals(0.5f, HeaderCollapse.smallTitleAlpha(0.875f), 1e-6f)
        assertEquals(1f, HeaderCollapse.smallTitleAlpha(1f), 0f)
    }

    @Test
    fun bigAndSmallNeverBothVisible() {
        for (i in 0..100) {
            val f = i / 100f
            assertEquals(0f, minOf(HeaderCollapse.bigTitleAlpha(f), HeaderCollapse.smallTitleAlpha(f)), 0f)
        }
    }

    @Test
    fun parallaxIsHalfSpeedAndOffWhenReduced() {
        assertEquals(-100f, HeaderCollapse.bigTitleTranslationY(-200f, reducedMotion = false), 0f)
        assertEquals(0f, HeaderCollapse.bigTitleTranslationY(-200f, reducedMotion = true), 0f)
    }
}
