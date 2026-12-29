package af.shizuku.manager.home.changelog

import af.shizuku.manager.home.ChangelogDialogFragment.ReleaseItem
import af.shizuku.manager.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseDigestTest {
    private fun release(
        tag: String,
        body: String,
        isNew: Boolean = true,
    ) = TimelineRelease.from(ReleaseItem(tag, "", "## What's new\n\n" + body.trimIndent(), isNew))

    private fun ReleaseDigest.items(kind: ChangeKind) =
        sections
            .firstOrNull { it.kind == kind }
            ?.items
            .orEmpty()
            .map { it.text }

    @Test
    fun mergesReleasesAndKeepsNewestWordingOfARepeatedChange() {
        val digest =
            ReleaseDigest.of(
                listOf(
                    release("13.7.0.r20", "### ✨ Features\n- **Edit layout** — now with undo.\n- **Stop button** — in the top bar."),
                    release("13.7.0.r10", "### ✨ Features\n- **Edit layout (experimental)** — drag rows."),
                ),
            )
        assertEquals(2, digest.releaseCount)
        assertEquals(
            listOf("**Edit layout** — now with undo.", "**Stop button** — in the top bar."),
            digest.items(ChangeKind.FEATURE),
        )
    }

    @Test
    fun securityEntriesHaveTheirOwnGroupAndReachTheHighlights() {
        val digest =
            ReleaseDigest.of(
                listOf(release("13.7.0.r20", "### 🔒 Security & Privacy\n- **Per-app scopes** — a.\n\n### 🛠 Fixes\n- **Pairing** — b.")),
            )
        assertEquals(1, digest.items(ChangeKind.SECURITY).size)
        assertEquals(listOf("Per-app scopes" to "a."), digest.highlights.map { it.headline to it.detail })
    }

    @Test
    fun aFixThatIsAlsoASecurityChangeKeepsASlotNextToFeatures() {
        val features = (1..3).joinToString("\n") { "- **Feature $it** — x." }
        val digest =
            ReleaseDigest.of(
                listOf(release("13.7.0.r20", "### ✨ Features\n$features\n\n### 🛠 Fixes\n- **Closed gap** — y. <!--labels: fix, security-->")),
            )
        assertEquals(1, digest.highlights.count { it.headline == "Closed gap" })
        assertEquals(3, digest.highlights.size)
    }

    @Test
    fun highlightsFromTheReleaseTableKeepTheirExperimentalLabel() {
        val body = "## 📦 Recent Releases\n| Release | Highlight |\n|---|---|\n| [13.7.0.r9](https://x.y) | feat: new thing (experimental) |"
        val changes = ChangelogParser.parse(body).flatMap { it.items }
        assertTrue(changes.toString(), changes.single().isExperimental)
    }

    @Test
    fun bareCommitsMoveToOtherWhenThereAreWrittenNotes() {
        val written = release("13.7.0.r20", "### ✨ Features\n- **Stop button** — x.")
        val bare = TimelineRelease.from(ReleaseItem("13.7.0.r19", "", "### Added\n- feat: wavy progress (1234567a)", true))
        val both = ReleaseDigest.of(listOf(written, bare))
        assertEquals(1, both.items(ChangeKind.FEATURE).size)
        assertEquals(listOf("Wavy progress"), both.items(ChangeKind.OTHER))
        // On its own, the commit is all there is, so it stays a feature.
        assertEquals(1, ReleaseDigest.of(listOf(bare)).items(ChangeKind.FEATURE).size)
    }

    @Test
    fun highlightsAreCappedMixedAndPutExperimentalLast() {
        val features =
            listOf("- **Lab toy (experimental)** — x.") + (1..12).map { "- **Feature $it** — x." }
        val digest =
            ReleaseDigest.of(
                listOf(
                    release(
                        "13.7.0.r20",
                        "### ✨ Features\n" + features.joinToString("\n") +
                            "\n\n### 🎨 Look & Feel\n- **New look** — x.\n\n### 🔒 Security\n- **Scopes** — x.",
                    ),
                ),
            )
        assertEquals(listOf("Feature 1", "Feature 2", "Scopes"), digest.highlights.map { it.headline })
    }

    @Test
    fun fixOnlyUpdateStillHasHighlights() {
        val digest = ReleaseDigest.of(listOf(release("13.7.0.r20", "### 🛠 Fixes\n- **Pairing** — x.")))
        assertEquals(listOf("Pairing"), digest.highlights.map { it.headline })
    }

    @Test
    fun fillerIsDroppedUnlessItIsAllThereIs() {
        val empty = TimelineRelease.from(ReleaseItem("13.7.0.r19", "", "", true))
        val real = release("13.7.0.r20", "### ✨ Features\n- **Stop button** — x.")
        assertEquals(1, ReleaseDigest.of(listOf(real, empty)).changeCount)
        assertEquals(1, ReleaseDigest.of(listOf(empty)).changeCount)
    }

    @Test
    fun poolPrefersUnseenReleases() {
        val a = release("13.7.0.r20", "- **A** — x.")
        val b = release("13.7.0.r10", "- **B** — x.", isNew = false)
        assertEquals(listOf(a), ReleaseDigest.pool(listOf(a, b)))
        assertEquals(listOf(b), ReleaseDigest.pool(listOf(b)))
    }

    @Test
    fun onlyReleasesUpToTheInstalledBuildAreNew() {
        assertTrue(UpdateChecker.isNewSince("13.7.0.r15", 10, 20))
        assertTrue(UpdateChecker.isNewSince("v13.7.0.r20", 10, 20))
        assertFalse(UpdateChecker.isNewSince("13.7.0.r10", 10, 20))
        assertFalse(UpdateChecker.isNewSince("13.7.0.r21", 10, 20))
        assertFalse(UpdateChecker.isNewSince("13.7.0.r15", 0, 20))
    }

    @Test
    fun maintenanceBuildsAddNothingToTheDigest() {
        val upkeep = release("13.7.0.r19", "### 🛠 Fixes & Improvements\n- **Maintenance build** — Behind-the-scenes upkeep.")
        val written = release("13.7.0.r20", "### 🛠 Fixes & Improvements\n- **Better translations** — x.")
        val digest = ReleaseDigest.of(listOf(written, upkeep))
        assertEquals(listOf("**Better translations** — x."), digest.sections.flatMap { s -> s.items.map { it.text } })
    }

    @Test
    fun issueLinksAndCreditsStayOnGitHub() {
        val entry = "- **Safer restores** — Checked first. ([#741](https://example.com/741), thanks @some-one and @other)"
        val digest = ReleaseDigest.of(listOf(release("13.7.0.r20", "### 🔒 Security\n$entry")))
        assertEquals(listOf("**Safer restores** — Checked first."), digest.items(ChangeKind.SECURITY))
    }

    @Test
    fun aChangeWithTwoLabelsIsCountedOnceButFoundUnderBoth() {
        val digest =
            ReleaseDigest.of(
                listOf(release("13.7.0.r20", "### 🛠 Fixes\n- **Safer updates** — x. <!--labels: fix, security-->\n- **Pairing** — y.")),
            )
        assertEquals(2, digest.changeCount)
        assertEquals(listOf(ChangeKind.SECURITY to 1, ChangeKind.FIX to 2), digest.groups.map { it.kind to it.items.size })
        // The Classic style lists every change, so it must not repeat one.
        assertEquals(1, Regex("Safer updates").findAll(digest.toMarkdown { it.name }).count())
    }
}
