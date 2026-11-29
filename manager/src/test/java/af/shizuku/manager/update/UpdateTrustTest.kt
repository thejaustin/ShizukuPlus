package af.shizuku.manager.update

import android.app.Application
import android.content.pm.Signature
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateTrustTest {
    @Test
    fun metadataDigestMustBelongToThisExactReleaseAndAsset() {
        val tag = "v13.6.0.r2551"
        val url = "https://github.com/thejaustin/ShizukuPlus/releases/download/$tag/Shizuku%2B-$tag.apk"
        val digest = "a".repeat(64)
        val asset =
            JSONObject()
                .put("name", "Shizuku+-$tag.apk")
                .put("browser_download_url", url)
                .put("digest", "sha256:$digest")
        val assets = JSONArray().put(asset)
        val release = JSONObject().put("tag_name", tag).put("assets", assets)
        assertEquals(digest, UpdateVerifier.releaseDigest(release, url))

        assertNull(UpdateVerifier.releaseDigest(release.put("tag_name", "other"), url))
        release.put("tag_name", tag)
        asset.put("digest", JSONObject.NULL)
        assertNull(UpdateVerifier.releaseDigest(release, url))
        asset.put("digest", "sha256:$digest").put("browser_download_url", "$url.other")
        assertNull(UpdateVerifier.releaseDigest(release, url))
        asset.put("browser_download_url", url)
        assets.put(asset)
        assertNull(UpdateVerifier.releaseDigest(release, url))
    }

    @Test
    fun unknownPartialOrUnrelatedSignersNeverQualifyForPrivilegedInstall() {
        val old = Signature(byteArrayOf(1))
        val new = Signature(byteArrayOf(2))
        val other = Signature(byteArrayOf(3))
        assertTrue(UpdateManager.acceptsUpdateSigner(setOf(old), setOf(old), emptySet()))
        assertTrue(UpdateManager.acceptsUpdateSigner(setOf(old), setOf(new), setOf(old, new)))
        assertTrue(UpdateManager.acceptsUpdateSigner(setOf(old, other), setOf(other, old), emptySet()))
        assertFalse(UpdateManager.acceptsUpdateSigner(emptySet(), setOf(new), setOf(new)))
        assertFalse(UpdateManager.acceptsUpdateSigner(setOf(old), emptySet(), setOf(old)))
        assertFalse(UpdateManager.acceptsUpdateSigner(setOf(new), setOf(old), setOf(old)))
        assertFalse(UpdateManager.acceptsUpdateSigner(setOf(old, other), setOf(old), setOf(old)))
    }
}
