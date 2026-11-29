package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.TrustedSigners
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.UserInfo
import com.google.gson.Gson
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.UserManagerApis
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeSignerPolicyTest {
    private val cert = byteArrayOf(1, 2, 3)
    private val digest = TrustedSigners.sha256Hex(cert)!!
    private val name = "org.example.client"
    private val uid = 10_025
    private var disk = "{}"
    private lateinit var manager: ShizukuConfigManager

    @BeforeEach
    fun setUp() {
        mockkStatic(ShizukuConfigManager::class, UserManagerApis::class, Android17Compat::class, PackageManagerApis::class)
        every { UserManagerApis.getUserIdsNoThrow() } returns emptyList()
        every { ShizukuConfigManager.load() } answers { Gson().fromJson(disk, ShizukuConfig::class.java) }
        every { ShizukuConfigManager.writeJson(any()) } answers { disk = firstArg() }
        profile(0, 0)
        profile(10, 100)
        install(name, uid, cert)
        every { PackageManagerApis.getPackagesForUidNoThrow(uid) } returns listOf(name)
        manager = ShizukuConfigManager { false }
    }

    @AfterEach
    fun tearDown() = unmockkAll()

    @Test
    fun `policy grants independently of ordinary permissions and revokes immediately`() {
        assertFalse(manager.runtimeSignerAllows(uid, true))
        assertTrue(manager.changeRuntimeSigner(0, digest, true))
        assertEquals(digest, manager.listRuntimeSigners(0))
        assertTrue(manager.runtimeSignerAllows(uid, true))
        assertEquals(mapOf(uid to setOf(name)), manager.takeRecipientsInProfile(0))
        assertTrue(Gson().fromJson(disk, ShizukuConfig::class.java).packages.isEmpty())
        val restarted = ShizukuConfigManager { false }
        assertTrue(restarted.runtimeSignerAllows(uid, true))
        assertTrue(restarted.changeRuntimeSigner(0, digest, false))
        assertFalse(restarted.runtimeSignerAllows(uid, true))
        assertEquals("", ShizukuConfigManager { false }.listRuntimeSigners(0))
    }

    @Test
    fun `work profile enrollment belongs only to that incarnation of the profile`() {
        val workUid = uid + 1_000_000
        install(name, workUid, cert)
        every { PackageManagerApis.getPackagesForUidNoThrow(workUid) } returns listOf(name)
        manager.changeRuntimeSigner(10, digest, true)
        assertTrue(manager.runtimeSignerAllows(workUid, true))
        assertFalse(manager.runtimeSignerAllows(uid, true))
        profile(10, 101)
        assertEquals("", manager.listRuntimeSigners(10))
        assertFalse(manager.runtimeSignerAllows(workUid, true))
        assertTrue(manager.takeRecipientsInProfile(10).isEmpty())
    }

    @Test
    fun `every package under a shared uid must have current enrolled signers`() {
        val sibling = "org.example.sibling"
        every { PackageManagerApis.getPackagesForUidNoThrow(uid) } returns listOf(name, sibling)
        manager.changeRuntimeSigner(0, digest, true)
        install(sibling, uid, cert)
        assertTrue(manager.runtimeSignerAllows(uid, true))
        install(sibling, uid, byteArrayOf(9))
        assertFalse(manager.runtimeSignerAllows(uid, true))
        every { Android17Compat.getPackageInfo(sibling, any(), 0) } returns null
        assertFalse(manager.runtimeSignerAllows(uid, true))
    }

    @Test
    fun `a failed write never activates an enrollment or acknowledges removal`() {
        assertFailsWith<IllegalArgumentException> { manager.changeRuntimeSigner(0, "invalid", true) }
        every { ShizukuConfigManager.writeJson(any()) } throws IOException("storage unavailable")
        assertFailsWith<IllegalStateException> { manager.changeRuntimeSigner(0, digest, true) }
        assertFalse(manager.runtimeSignerAllows(uid, true))
        every { ShizukuConfigManager.writeJson(any()) } answers { disk = firstArg() }
        manager.changeRuntimeSigner(0, digest, true)
        every { ShizukuConfigManager.writeJson(any()) } throws IOException("storage unavailable")
        assertFailsWith<IllegalStateException> { manager.changeRuntimeSigner(0, digest, false) }
        assertTrue(manager.runtimeSignerAllows(uid, true))
    }

    private fun profile(user: Int, serial: Int) {
        every { UserManagerApis.getUserInfo(user) } returns UserInfo().apply {
            id = user
            serialNumber = serial
        }
    }

    @Suppress("DEPRECATION")
    private fun install(pkg: String, fullUid: Int, bytes: ByteArray) {
        val cert = mockk<Signature>()
        every { cert.toByteArray() } returns bytes
        every { Android17Compat.getPackageInfo(pkg, any(), fullUid / 100_000) } returns PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply { uid = fullUid; flags = ApplicationInfo.FLAG_INSTALLED }
            signatures = arrayOf(cert)
        }
    }
}
