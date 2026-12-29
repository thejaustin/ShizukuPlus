package af.shizuku.manager.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartCardMigrationTest {
    private val defaults = listOf(2L, 16L, 3L, 4L, 5L, 8L)

    @Test fun oldOrderGetsAdaptiveCardInPlaceOfFirstStartCard() {
        val merged = StartCardMigration.mergeOrder(listOf(8L, 4L, 3L, 2L), defaults)
        assertEquals(listOf(8L, 16L, 4L, 3L, 2L, 5L), merged)
    }

    @Test fun orderWithAdaptiveCardIsKept() {
        val merged = StartCardMigration.mergeOrder(listOf(8L, 16L, 2L, 3L, 4L, 5L), defaults)
        assertEquals(listOf(8L, 16L, 2L, 3L, 4L, 5L), merged)
    }

    @Test fun restoredOldBackupMigratesAgain() {
        val once = StartCardMigration.mergeOrder(listOf(3L, 4L, 5L), defaults)
        val again = StartCardMigration.mergeOrder(listOf(3L, 4L, 5L), defaults)
        assertEquals(once, again)
        assertTrue(16L in once)
    }

    @Test fun emptySavedUsesDefaults() {
        assertEquals(defaults, StartCardMigration.mergeOrder(null, defaults))
        assertEquals(defaults, StartCardMigration.mergeOrder(emptyList(), defaults))
    }

    @Test fun hiddenMapping() {
        assertTrue(StartCardMigration.isHidden(16, setOf("16")))
        assertTrue(StartCardMigration.isHidden(16, setOf("3", "4", "5")))
        assertFalse(StartCardMigration.isHidden(16, setOf("3", "4")))
        assertFalse(StartCardMigration.isHidden(16, emptySet()))
        assertTrue(StartCardMigration.isHidden(3, setOf("3")))
    }

    @Test fun togglingAdaptiveCardClearsAliases() {
        val shown = StartCardMigration.toggled(16, setOf("3", "4", "5", "8"))
        assertEquals(setOf("8"), shown)
        val hidden = StartCardMigration.toggled(16, setOf("8"))
        assertEquals(setOf("8", "16"), hidden)
    }

    @Test fun togglingOtherCardsIsPlain() {
        assertEquals(setOf("8"), StartCardMigration.toggled(8, emptySet()))
        assertEquals(emptySet<String>(), StartCardMigration.toggled(8, setOf("8")))
    }

    @Test fun renderedCardsFollowTheSwitch() {
        assertTrue(StartCardMigration.isRendered(16, combined = true))
        assertFalse(StartCardMigration.isRendered(3, combined = true))
        assertFalse(StartCardMigration.isRendered(16, combined = false))
        assertTrue(StartCardMigration.isRendered(5, combined = false))
        assertTrue(StartCardMigration.isRendered(8, combined = true))
    }
}
