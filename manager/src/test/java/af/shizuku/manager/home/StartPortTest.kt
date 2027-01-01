package af.shizuku.manager.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartPortTest {
    /** #791: stopping turned USB debugging off, the property still said 5555, and Start hung on it. */
    @Test
    fun aPortNothingAnswersOnIsNotLive() {
        assertTrue(StartPort.isStale(sysPropPort = 5555, answeringPort = -1, probed = true))
        assertEquals(-1, StartPort.live(answeringPort = -1, sysPropPort = 5555, discoveredPort = -1, probed = true))
        assertEquals(37123, StartPort.live(answeringPort = -1, sysPropPort = 5555, discoveredPort = 37123, probed = true))
    }

    @Test
    fun anAnsweringPortWins() {
        assertFalse(StartPort.isStale(sysPropPort = 5555, answeringPort = 5555, probed = true))
        assertEquals(5555, StartPort.live(answeringPort = 5555, sysPropPort = 4444, discoveredPort = 37123, probed = true))
    }

    /** With the probe switched off there is nothing to judge the property by, so it is trusted as before. */
    @Test
    fun withoutAProbeThePropertyIsTrusted() {
        assertFalse(StartPort.isStale(sysPropPort = 5555, answeringPort = -1, probed = false))
        assertEquals(5555, StartPort.live(answeringPort = -1, sysPropPort = 5555, discoveredPort = -1, probed = false))
    }

    @Test
    fun noPortAnywhere() {
        assertFalse(StartPort.isStale(sysPropPort = -1, answeringPort = -1, probed = true))
        assertEquals(-1, StartPort.live(answeringPort = -1, sysPropPort = -1, discoveredPort = 0, probed = true))
    }
}
