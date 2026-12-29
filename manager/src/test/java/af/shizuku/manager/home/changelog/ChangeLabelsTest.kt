package af.shizuku.manager.home.changelog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeLabelsTest {
    private fun only(body: String) = ChangelogParser.parse(body).flatMap { it.items }.single()

    @Test
    fun theTitleTellsPrivacyFromSecurity() {
        assertEquals(ChangeKind.PRIVACY, only("### 🔒 Security & Privacy\n- **Personal data, per app** — You choose.").kind)
        assertEquals(ChangeKind.SECURITY, only("### 🔒 Security & Privacy\n- **Safer app restores** — Checked first.").kind)
        val both = only("### 🔒 Security & Privacy\n- **Backups keep your secrets** — They're encrypted now.")
        assertEquals(setOf(ChangeKind.PRIVACY, ChangeKind.SECURITY), both.kinds)
    }

    @Test
    fun aFixCanAlsoBeASecurityOrLookChange() {
        val secure = only("### 🛠 Fixes\n- **Safer updates** — A tampered file is refused.")
        assertEquals(ChangeKind.FIX, secure.kind)
        assertEquals(setOf(ChangeKind.SECURITY), secure.also)
        assertEquals(setOf(ChangeKind.UI), only("### 🛠 Fixes\n- **No more jumpy cards** — They stay put.").also)
        assertTrue(only("### 🛠 Fixes\n- **Pairing** — It works with the January security patch.").also.isEmpty())
    }

    @Test
    fun writtenLabelsWinOverTheGuess() {
        val c = only("### ✨ Features\n- **New theme** — Pretty. <!--labels: privacy, fix--><!--try: some_key-->")
        assertEquals(ChangeKind.PRIVACY, c.kind)
        assertEquals(setOf(ChangeKind.FIX), c.also)
        assertEquals("some_key", c.settingKey)
        assertEquals("**New theme** — Pretty.", c.text)
        assertEquals(ChangeKind.FEATURE, only("### ✨ Features\n- **A** — b. <!--labels: typo-->").kind)
    }

    @Test
    fun labelsSurviveASeparateAppWording() {
        val c = only("### 🛠 Fixes\n- **Dev title (experimental)** — x. <!--app: **Plain title** — y.--><!--labels: security-->")
        assertEquals(ChangeKind.SECURITY, c.kind)
        assertEquals("Plain title", c.headline)
        assertTrue(c.isExperimental)
    }

    @Test
    fun experimentalIsALabelAndSortsLast() {
        val items = ChangelogParser.parse("### ✨ Features\n- **Lab toy (experimental)** — x.\n- **Real thing** — y.").single().items
        assertEquals(listOf("Real thing", "Lab toy"), items.map { it.headline })
        assertEquals(listOf(false, true), items.map { it.isExperimental })
    }

    @Test
    fun commitSubjectsAreNotGuessedAt() {
        val c = only("### Bug Fixes\n- fix: theme colour of the security card")
        assertEquals(setOf(ChangeKind.FIX), c.kinds)
        assertFalse(c.isExperimental)
        assertNull(c.settingKey)
    }

    @Test
    fun developerChangesHaveTheirOwnGroup() {
        assertEquals(ChangeKind.DEVELOPER, only("### 🛠️ For app developers\n- **More device controls** — location and more.").kind)
    }
}
