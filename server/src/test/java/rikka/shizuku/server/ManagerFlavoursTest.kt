package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The server chooses the manager flavour once, at start-up. A package manager that does not
 * answer must never make another package name the manager.
 */
class ManagerFlavoursTest {

    @BeforeEach
    fun setup() {
        mockkStatic(Android17Compat::class)
        every { Android17Compat.getPackageInfo(any(), any(), any()) } returns null
    }

    @AfterEach
    fun teardown() {
        unmockkAll()
        ServerConstants.MANAGER_APPLICATION_ID = ServerConstants.PLUS_APPLICATION_ID
    }

    @Test
    fun `start-up chooses Plus when the Plus APK started the server`() {
        installed(ServerConstants.PLUS_APPLICATION_ID, PLUS_APK)
        assertTrue(ManagerFlavours.chooseAtStartUp(PLUS_APK))
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
    }

    @Test
    fun `start-up chooses Drop-In when Plus is absent and the Drop-In APK started the server`() {
        installed(ServerConstants.DROPIN_APPLICATION_ID, DROPIN_APK)
        assertTrue(ManagerFlavours.chooseAtStartUp(DROPIN_APK))
        assertEquals(ServerConstants.DROPIN_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
    }

    @Test
    fun `start-up does not choose a Drop-In package that did not start the server`() {
        // Started from the Plus APK, whose lookup does not answer: the Drop-In-named package is
        // some other app.
        installed(ServerConstants.DROPIN_APPLICATION_ID, "/data/app/other/base.apk")
        assertFalse(ManagerFlavours.chooseAtStartUp(PLUS_APK))
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
    }

    @Test
    fun `start-up retries a Plus lookup that did not answer`() {
        installed(ServerConstants.DROPIN_APPLICATION_ID, "/data/app/other/base.apk")
        var asked = 0
        every { Android17Compat.getPackageInfo(ServerConstants.PLUS_APPLICATION_ID, any(), 0) } answers {
            asked++
            if (asked < 3) throw IllegalStateException("package manager not answering")
            signedApk(PLUS_APK, 1)
        }
        assertTrue(ManagerFlavours.chooseAtStartUp(PLUS_APK))
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
        assertEquals(3, asked)
    }

    @Test
    fun `start-up gives up when no manager is found`() {
        assertFalse(ManagerFlavours.chooseAtStartUp(PLUS_APK))
    }

    @Test
    fun `start-up chooses the flavour whose APK started the server, not Plus by name`() {
        // The Drop-In APK started the server; a package under the Plus name is also installed.
        installed(ServerConstants.PLUS_APPLICATION_ID, "/data/app/other/base.apk")
        installed(ServerConstants.DROPIN_APPLICATION_ID, DROPIN_APK)
        assertTrue(ManagerFlavours.chooseAtStartUp(DROPIN_APK))
        assertEquals(ServerConstants.DROPIN_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ManagerFlavours.otherApplicationId())
    }

    @Test
    fun `start-up promotes nothing when the APK that started the server is neither flavour`() {
        installed(ServerConstants.PLUS_APPLICATION_ID, PLUS_APK)
        installed(ServerConstants.DROPIN_APPLICATION_ID, DROPIN_APK)
        assertFalse(ManagerFlavours.chooseAtStartUp("/data/local/tmp/copy.apk"))
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
    }

    @Test
    fun `start-up from the Plus APK chooses Plus with Drop-In also installed`() {
        installed(ServerConstants.PLUS_APPLICATION_ID, PLUS_APK)
        installed(ServerConstants.DROPIN_APPLICATION_ID, DROPIN_APK)
        assertTrue(ManagerFlavours.chooseAtStartUp(PLUS_APK))
        assertEquals(ServerConstants.PLUS_APPLICATION_ID, ServerConstants.MANAGER_APPLICATION_ID)
    }

    @Test
    fun `replacement under the same manager id must still have the pinned signer`() {
        installed(ServerConstants.PLUS_APPLICATION_ID, PLUS_APK)
        assertTrue(ManagerFlavours.chooseAtStartUp(PLUS_APK))
        installed(ServerConstants.PLUS_APPLICATION_ID, "/data/app/update/base.apk")
        assertEquals("/data/app/update/base.apk", ManagerFlavours.primary()?.sourceDir)
        installed(ServerConstants.PLUS_APPLICATION_ID, "/data/app/replacement/base.apk", 2)
        assertEquals(null, ManagerFlavours.primary())
    }

    private fun installed(packageName: String, apk: String, key: Byte = 1) {
        every { Android17Compat.getPackageInfo(packageName, any(), 0) } returns signedApk(apk, key)
    }

    @Suppress("DEPRECATION")
    private fun signedApk(apk: String, key: Byte): PackageInfo {
        val signature = mockk<Signature>()
        every { signature.toByteArray() } returns byteArrayOf(key)
        return PackageInfo().apply {
            applicationInfo = ApplicationInfo().apply {
                uid = 10_050
                sourceDir = apk
                publicSourceDir = apk
            }
            signatures = arrayOf(signature)
        }
    }

    private companion object {
        const val PLUS_APK = "/data/app/plus/base.apk"
        const val DROPIN_APK = "/data/app/dropin/base.apk"
    }
}
