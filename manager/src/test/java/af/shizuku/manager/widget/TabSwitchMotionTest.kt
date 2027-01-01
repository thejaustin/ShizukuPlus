package af.shizuku.manager.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class TabSwitchMotionTest {
    private val home = 1
    private val apps = 2
    private val hub = 3
    private val settings = 4

    @Test
    fun pageComesFromTheSideItsTabIsOn() {
        val order = listOf(home, apps, hub, settings)
        assertEquals(1, TabSwitchMotion.direction(order, home, settings))
        assertEquals(-1, TabSwitchMotion.direction(order, settings, home))
    }

    @Test
    fun movingHomeTurnsTheSlideRound() {
        val homeLast = listOf(apps, hub, settings, home)
        assertEquals(1, TabSwitchMotion.direction(homeLast, apps, home))
        assertEquals(-1, TabSwitchMotion.direction(homeLast, home, hub))
        val homeCentre = listOf(apps, home, hub)
        assertEquals(1, TabSwitchMotion.direction(homeCentre, apps, home))
        assertEquals(-1, TabSwitchMotion.direction(homeCentre, hub, home))
    }

    @Test
    fun aTabThatIsOffTheBarHasNoSide() {
        assertEquals(0, TabSwitchMotion.direction(listOf(home, apps), settings, home))
        assertEquals(0, TabSwitchMotion.direction(listOf(home, apps), home, settings))
        assertEquals(0, TabSwitchMotion.direction(listOf(home, apps), home, home))
    }
}
