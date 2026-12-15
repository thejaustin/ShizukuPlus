package af.shizuku.manager.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseAssetsTest {
    private val tag = "v13.6.0.r2551"
    private val standard = "Shizuku+-$tag.apk"
    private val dropIn = "Shizuku+-Drop-In-$tag.apk"
    private val abis = arrayOf("arm64-v8a")
    private val release = "${ReleaseUrls.PAGE}/download/$tag"

    @Test
    fun officialAndManagedAssetsStayInTheirFlavour() {
        val names = listOf("Shizuku+-Compat-Hub-$tag.apk", dropIn, standard)
        assertEquals(standard, UpdateChecker.selectApkAssetName(names, false, abis, tag))
        assertEquals(dropIn, UpdateChecker.selectApkAssetName(names, true, abis, tag))
        assertNull(UpdateChecker.selectApkAssetName(listOf(dropIn), false, abis, tag))
        val arm = "Shizuku+-$tag-arm64-v8a.apk"
        assertEquals(arm, UpdateChecker.selectApkAssetName(names + arm, false, abis, tag))
    }

    @Test
    fun encodedPlusSignResolvesToReleaseChecksumFile() {
        val assetUrl = "$release/Shizuku%2B-$tag.apk"
        assertEquals("$release/SHA256SUMS", UpdateVerifier.checksumsUrlFor(assetUrl))
        assertEquals(standard, UpdateVerifier.assetNameOf(assetUrl))
        assertNull(UpdateVerifier.checksumsUrlFor("$release/foo%2Fbar.apk"))
    }

    @Test
    fun chosenAssetMustMatchThisBuildsRepositoryReleaseAndFlavour() {
        val asset = "$release/Shizuku%2B-Drop-In-$tag.apk"
        val otherRepo = if (af.shizuku.manager.BuildConfig.RELEASE_REPOSITORY == "thejaustin/ShizukuPlus") "frdminc/ShizukuPlus" else "thejaustin/ShizukuPlus"
        assertTrue(UpdateVerifier.isExpectedAsset(asset, tag, dropIn))
        assertFalse(UpdateVerifier.isExpectedAsset(asset, tag, standard))
        assertFalse(UpdateVerifier.isExpectedAsset(asset, "v13.6.0.r0", dropIn))
        assertFalse(UpdateVerifier.isExpectedAsset(asset.replace(af.shizuku.manager.BuildConfig.RELEASE_REPOSITORY, otherRepo), tag, dropIn))
        assertEquals("${ReleaseUrls.PAGE}/tag/$tag", ReleaseUrls.tagPage(tag))
        assertEquals(ReleaseUrls.PAGE, ReleaseUrls.tagPage("../elsewhere"))
    }
}
