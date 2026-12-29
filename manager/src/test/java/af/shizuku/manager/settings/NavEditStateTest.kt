package af.shizuku.manager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavEditStateTest {
    private fun state(vararg keys: String) = NavEditState(NavConfig(keys.toList(), "docked", "labeled"))

    private val defaults = NavConfig(listOf("home", "apps", "hub", "settings"), "docked", "labeled")

    @Test
    fun removeKeepsAtLeastTwoTabs() {
        val two = state("home", "settings")
        assertSame(two, two.remove("home"))
        assertFalse(two.canRemove)
        val three = state("home", "apps", "settings").remove("apps")
        assertEquals(listOf("home", "settings"), three.keys)
        assertEquals(NavChange.Removed("apps"), three.lastChange)
    }

    @Test
    fun removeUnknownKeyIsIgnored() {
        val s = state("home", "apps", "settings")
        assertSame(s, s.remove("doctor"))
    }

    @Test
    fun addAppendsUnderTheLimit() {
        val s = state("home", "settings").add("apps")
        assertEquals(listOf("home", "settings", "apps"), s.keys)
        assertNull(s.pendingReplace)
        assertEquals(NavChange.Added("apps"), s.lastChange)
    }

    @Test
    fun addExistingKeyIsIgnored() {
        val s = state("home", "settings")
        assertSame(s, s.add("home"))
    }

    @Test
    fun addWhenFullEntersReplaceInsteadOfAdding() {
        val full = state("home", "apps", "hub", "doctor", "settings")
        val s = full.add("terminal")
        assertEquals(full.keys, s.keys)
        assertEquals("terminal", s.pendingReplace)
        assertFalse(s.canUndo)
    }

    @Test
    fun replaceSwapsInPlaceInTwoSteps() {
        val s = state("home", "apps", "hub", "doctor", "settings").add("terminal").replace("hub")
        assertEquals(listOf("home", "apps", "terminal", "doctor", "settings"), s.keys)
        assertNull(s.pendingReplace)
        assertEquals(NavChange.Replaced(removed = "hub", added = "terminal"), s.lastChange)
        assertEquals(5, s.keys.size)
    }

    @Test
    fun replaceWithoutPendingDoesNothing() {
        val s = state("home", "apps", "hub", "doctor", "settings")
        assertSame(s, s.replace("hub"))
    }

    @Test
    fun cancelReplaceClearsPending() {
        val s = state("home", "apps", "hub", "doctor", "settings").add("terminal").cancelReplace()
        assertNull(s.pendingReplace)
        assertFalse(s.canUndo)
    }

    @Test
    fun replaceTargetOutsideTheBarCancels() {
        val s = state("home", "apps", "hub", "doctor", "settings").add("terminal").replace("plugins")
        assertNull(s.pendingReplace)
        assertEquals(5, s.keys.size)
        assertFalse(s.keys.contains("terminal"))
    }

    @Test
    fun removeAlsoClearsPendingReplace() {
        val s = state("home", "apps", "hub", "doctor", "settings").add("terminal").remove("hub")
        assertNull(s.pendingReplace)
        assertEquals(4, s.keys.size)
    }

    @Test
    fun presetRespectsLimits() {
        val s = state("home", "settings")
        assertSame(s, s.applyPreset(listOf("home")))
        assertSame(s, s.applyPreset(listOf("a", "b", "c", "d", "e", "f")))
        assertSame(s, s.applyPreset(listOf("home", "settings")))
        val p = s.applyPreset(listOf("apps", "home", "settings"))
        assertEquals(listOf("apps", "home", "settings"), p.keys)
        assertEquals(NavChange.Preset, p.lastChange)
    }

    @Test
    fun undoRestoresEachStepInOrder() {
        val start = state("home", "apps", "hub", "doctor", "settings")
        val s = start.remove("hub").add("terminal").applyPreset(listOf("home", "settings"))
        val u1 = s.undo()
        assertEquals(listOf("home", "apps", "doctor", "settings", "terminal"), u1.keys)
        val u2 = u1.undo()
        assertEquals(listOf("home", "apps", "doctor", "settings"), u2.keys)
        val u3 = u2.undo()
        assertEquals(start.keys, u3.keys)
        assertFalse(u3.canUndo)
        assertSame(u3, u3.undo())
    }

    @Test
    fun undoReplaceBringsBackTheOldTab() {
        val start = state("home", "apps", "hub", "doctor", "settings")
        val s = start.add("terminal").replace("apps").undo()
        assertEquals(start.keys, s.keys)
    }

    @Test
    fun resetRestoresStyleAndLabelsAndUndoesTogether() {
        val changed =
            state("home", "settings").withStyle("capsule").withLabelMode("unlabeled")
        val r = changed.reset(defaults)
        assertEquals(defaults, r.config)
        assertEquals(NavChange.Reset, r.lastChange)
        val back = r.undo()
        assertEquals(changed.config, back.config)
    }

    @Test
    fun undoOfATabStepKeepsALaterStyleChoice() {
        val s = state("home", "apps", "settings").remove("apps").withStyle("capsule").undo()
        assertEquals(listOf("home", "apps", "settings"), s.keys)
        assertEquals("capsule", s.config.style)
    }

    @Test
    fun resetWhenAlreadyDefaultIsNotAnUndoStep() {
        val s = NavEditState(defaults).reset(defaults)
        assertFalse(s.canUndo)
    }

    @Test
    fun moveReordersWithoutUndoStep() {
        val s = state("home", "apps", "settings").move(2, 0)
        assertEquals(listOf("settings", "home", "apps"), s.keys)
        assertFalse(s.canUndo)
        assertSame(s, s.move(5, 0))
    }

    @Test
    fun undoStackIsCapped() {
        var s = state("home", "settings")
        repeat(30) { i -> s = if (i % 2 == 0) s.add("apps") else s.remove("apps") }
        assertEquals(NavEditState.MAX_UNDO, s.undoStack.size)
        assertTrue(s.canUndo)
    }

    @Test
    fun moveToStartAndEndReorders() {
        val s = state("home", "apps", "hub", "settings")
        assertEquals(listOf("hub", "home", "apps", "settings"), s.move(2, 0).keys)
        assertEquals(listOf("home", "hub", "settings", "apps"), s.move(1, 3).keys)
    }

    @Test
    fun moveOutOfRangeOrSameSlotIsIgnored() {
        val s = state("home", "apps", "hub")
        assertSame(s, s.move(1, 1))
        assertSame(s, s.move(-1, 1))
        assertSame(s, s.move(0, 3))
    }

    @Test
    fun moveKeepsUndoHistoryAndPendingReplace() {
        val full = state("home", "apps", "hub", "doctor", "settings").remove("hub").add("terminal").add("hub")
        val pending = full.add("plugins")
        val moved = pending.move(0, 2)
        assertEquals(pending.undoStack, moved.undoStack)
        assertEquals(pending.lastChange, moved.lastChange)
        assertEquals("plugins", moved.pendingReplace)
    }

    @Test
    fun undoAfterMoveOnlyRestoresTheTabsOfThatStep() {
        val removed = state("home", "apps", "hub", "settings").remove("hub")
        val moved = removed.move(0, 2)
        assertEquals(listOf("home", "apps", "hub", "settings"), moved.undo().keys)
    }
}
