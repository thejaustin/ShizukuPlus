package af.shizuku.manager.home.changelog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeTopicTest {
    @Test
    fun theHeadlineDecidesBeforeTheDetail() {
        assertEquals(ChangeTopic.LOOK, ChangeTopic.match("**Compact Home cards** — also in a work profile"))
        assertEquals(ChangeTopic.PROFILES, ChangeTopic.match("**Smaller fixes** — the work profile copy is quiet now"))
        assertEquals(ChangeTopic.MORE, ChangeTopic.match("**Smaller fixes**"))
    }

    @Test
    fun oneTopicIsNotGrouped() {
        assertTrue(ChangeTopic.group(listOf("**Home cards**", "**Theme colours**").map { Change(it, ChangeKind.FIX) }).isEmpty())
    }

    @Test
    fun groupingKeepsEveryChange() {
        val items = listOf("**Home cards**", "**Watchdog restarts**", "**Batch app management**", "**Something**").map { Change(it, ChangeKind.FIX) }
        assertEquals(
            items.toSet(),
            ChangeTopic
                .group(items)
                .values
                .flatten()
                .toSet(),
        )
    }

    @Test
    fun securityHasItsOwnSectionAndSubheadingsStayFixes() {
        val sections =
            ChangelogParser.parse(
                """
                ### Security & Privacy
                - **Apps can't hand out access** — refused now
                ### Bug Fixes
                #### Manager App (UI)
                - **Cards overlap** — they don't any more
                ### Look & Feel
                - **New icons** — drawn again
                """.trimIndent(),
            )
        assertEquals(listOf(ChangeKind.SECURITY, ChangeKind.FIX, ChangeKind.UI), sections.map { it.kind })
    }
}
