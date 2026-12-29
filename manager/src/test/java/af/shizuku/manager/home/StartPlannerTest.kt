package af.shizuku.manager.home

import af.shizuku.manager.home.StartMethod.COMPUTER
import af.shizuku.manager.home.StartMethod.ROOT
import af.shizuku.manager.home.StartMethod.WIRELESS_ADB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartPlannerTest {
    private val all = setOf(ROOT, WIRELESS_ADB, COMPUTER)

    // Launch mode stickiness
    @Test fun explicitModeSurvivesObservingTheOtherUid() {
        assertEquals(1, StartPlanner.modeAfterObserving(stored = 1, running = true, uid = 0))
        assertEquals(0, StartPlanner.modeAfterObserving(stored = 0, running = true, uid = 2000))
    }

    @Test fun unknownModeIsInferredFromUid() {
        assertEquals(0, StartPlanner.modeAfterObserving(-1, true, 0))
        assertEquals(1, StartPlanner.modeAfterObserving(-1, true, 2000))
        assertEquals(1, StartPlanner.modeAfterObserving(-1, true, 1000))
    }

    @Test fun unknownModeStaysUnknownWhileStopped() {
        assertEquals(-1, StartPlanner.modeAfterObserving(-1, false, 0))
    }

    @Test fun modeMapping() {
        assertEquals(ROOT, StartPlanner.lastUsedOf(0))
        assertEquals(WIRELESS_ADB, StartPlanner.lastUsedOf(1))
        assertNull(StartPlanner.lastUsedOf(-1))
        assertEquals(0, StartPlanner.modeOf(ROOT))
        assertEquals(1, StartPlanner.modeOf(WIRELESS_ADB))
        assertEquals(1, StartPlanner.modeOf(COMPUTER))
    }

    @Test fun preferenceParsing() {
        assertNull(StartPlanner.preferenceOf("auto"))
        assertNull(StartPlanner.preferenceOf(null))
        assertNull(StartPlanner.preferenceOf("garbage"))
        assertEquals(ROOT, StartPlanner.preferenceOf("root"))
        assertEquals(WIRELESS_ADB, StartPlanner.preferenceOf("wadb"))
        assertEquals(COMPUTER, StartPlanner.preferenceOf("adb"))
    }

    // Automatic
    @Test fun autoKeepsLastUsedWhenAvailable() {
        assertEquals(WIRELESS_ADB, StartPlanner.plan(null, WIRELESS_ADB, false, all).method)
        assertEquals(ROOT, StartPlanner.plan(null, ROOT, true, all).method)
    }

    @Test fun autoFallsToRootThenWirelessWhenLastGone() {
        assertEquals(ROOT, StartPlanner.plan(null, WIRELESS_ADB, false, setOf(ROOT)).method)
        assertEquals(WIRELESS_ADB, StartPlanner.plan(null, ROOT, false, setOf(WIRELESS_ADB)).method)
    }

    @Test fun autoWithNothingUsedPrefersRootThenWireless() {
        assertEquals(ROOT, StartPlanner.plan(null, null, false, all).method)
        assertEquals(WIRELESS_ADB, StartPlanner.plan(null, null, false, setOf(WIRELESS_ADB)).method)
    }

    @Test fun unknownModeWithWirelessSetUpPrefersWirelessOverRoot() {
        assertEquals(WIRELESS_ADB, StartPlanner.plan(null, null, true, all).method)
    }

    @Test fun unknownModeWithWirelessSetUpButUnusableFallsToRoot() {
        assertEquals(ROOT, StartPlanner.plan(null, null, true, setOf(ROOT)).method)
    }

    @Test fun nothingAvailableGivesNoMethod() {
        val plan = StartPlanner.plan(null, null, true, emptySet())
        assertNull(plan.method)
        assertEquals(false, plan.pinnedUnavailable)
    }

    @Test fun autoNeverPicksComputer() {
        assertNull(StartPlanner.plan(null, null, false, setOf(COMPUTER)).method)
    }

    // Pinned
    @Test fun pinnedAvailableIsUsedEvenIfLastWasOther() {
        assertEquals(ROOT, StartPlanner.plan(ROOT, WIRELESS_ADB, true, all).method)
    }

    @Test fun pinnedUnavailableIsNotSwitched() {
        val plan = StartPlanner.plan(ROOT, WIRELESS_ADB, true, setOf(WIRELESS_ADB))
        assertNull(plan.method)
        assertTrue(plan.pinnedUnavailable)
    }

    // Menu and fallback
    @Test fun menuListsAvailableThenOptionallyUnavailable() {
        assertEquals(listOf(COMPUTER), StartPlanner.menuOrder(ROOT, setOf(ROOT, COMPUTER), false))
        assertEquals(listOf(COMPUTER, WIRELESS_ADB), StartPlanner.menuOrder(ROOT, setOf(ROOT, COMPUTER), true))
        assertEquals(emptyList<StartMethod>(), StartPlanner.menuOrder(ROOT, setOf(ROOT), false))
    }

    @Test fun fallbackTriesTheOtherAutoMethodOnce() {
        assertEquals(WIRELESS_ADB, StartPlanner.fallbackFor(ROOT, all))
        assertEquals(ROOT, StartPlanner.fallbackFor(WIRELESS_ADB, all))
        assertNull(StartPlanner.fallbackFor(ROOT, setOf(ROOT)))
        assertNull(StartPlanner.fallbackFor(COMPUTER, all))
    }
}
