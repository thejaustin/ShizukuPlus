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
        mockkStatic(ShizukuConfigManager::class, UserManagerApis::class, UserListCompat::class, Android17Compat::class, PackageManagerApis::class)
        every { UserListCompat.getUserIdsNoThrow() } returns emptyList()
        every { ShizukuConfigManager.load() } answers { Gson().fromJson(disk, ShizukuConfig::class.java) }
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
        manager.replaceRuntimeSigners(0, digest)
        assertEquals(digest, manager.listRuntimeSigners(0))
        assertTrue(manager.runtimeSignerAllows(uid, true))
        assertEquals(mapOf(uid to setOf(name)), manager.recipientsInProfile(0))
        assertTrue(Gson().fromJson(disk, ShizukuConfig::class.java).packages.isEmpty())
        // Neither an existing shell config nor an edited one can populate enrollments at boot.
        disk = """{"clientSignerPolicies":{"0/0":["$digest"]}}"""
        val restarted = ShizukuConfigManager { false }
        assertFalse(restarted.runtimeSignerAllows(uid, true))
        restarted.replaceRuntimeSigners(0, digest)
        assertTrue(restarted.runtimeSignerAllows(uid, true))
        restarted.replaceRuntimeSigners(0, "")
        assertFalse(restarted.runtimeSignerAllows(uid, true))
        assertEquals("", ShizukuConfigManager { false }.listRuntimeSigners(0))
    }

    @Test
    fun `work profile enrollment belongs only to that incarnation of the profile`() {
        val workUid = uid + 1_000_000
        install(name, workUid, cert)
        every { PackageManagerApis.getPackagesForUidNoThrow(workUid) } returns listOf(name)
        manager.replaceRuntimeSigners(10, digest)
        assertTrue(manager.runtimeSignerAllows(workUid, true))
        assertFalse(manager.runtimeSignerAllows(uid, true))
        profile(10, 101)
        assertEquals("", manager.listRuntimeSigners(10))
        assertFalse(manager.runtimeSignerAllows(workUid, true))
        assertTrue(manager.recipientsInProfile(10).isEmpty())
    }

    @Test
    fun `every package under a shared uid must have current enrolled signers`() {
        val sibling = "org.example.sibling"
        every { PackageManagerApis.getPackagesForUidNoThrow(uid) } returns listOf(name, sibling)
        manager.replaceRuntimeSigners(0, digest)
        install(sibling, uid, cert)
        assertTrue(manager.runtimeSignerAllows(uid, true))
        install(sibling, uid, byteArrayOf(9))
        assertFalse(manager.runtimeSignerAllows(uid, true))
        every { Android17Compat.getPackageInfo(sibling, any(), 0) } returns null
        assertFalse(manager.runtimeSignerAllows(uid, true))
    }

    @Test
    fun `removal is idempotent and pending cleanup survives retries until acknowledged`() {
        manager.replaceRuntimeSigners(0, digest)
        assertTrue(manager.runtimeSignerAllows(uid, true))
        manager.replaceRuntimeSigners(0, "")
        val pending = manager.recipientsInProfile(0)
        manager.replaceRuntimeSigners(0, "")
        assertEquals(pending, manager.recipientsInProfile(0))
        manager.finishRecipientTeardown(0, uid, pending.getValue(uid))
        assertTrue(manager.recipientsInProfile(0).isEmpty())
    }

    @Test
    fun `user-service class names and explicit tags are isolated by the server-assigned profile`() {
        val tag = ShizukuUserServiceManager.profileTag("0/0", "Example", null)
        assertEquals(tag, ShizukuUserServiceManager.profileTag("0/0", "Ignored", "Example"))
        assertFalse(tag == ShizukuUserServiceManager.profileTag("10/101", "Example", null))
        assertFalse(tag == ShizukuUserServiceManager.profileTag("10/101", "Ignored", tag))
        assertFalse(ShizukuUserServiceManager.profileTag("10/100", "Example", null) ==
            ShizukuUserServiceManager.profileTag("10/101", "Example", null))
    }

    @Test
    fun `a launch token must still belong to a live record in the originating profile`() {
        val services = ShizukuUserServiceManager { false }
        val record = object : UserServiceRecord(1, true, name, 0) {
            override fun removeSelf() = services.onUserServiceRecordRemoved(this)
        }
        val info = Android17Compat.getPackageInfo(name, ManagerFlavours.signerFlags(), 0)!!
        info.applicationInfo!!.sourceDir = "/data/app/policy-test/base.apk"
        services.onUserServiceRecordCreated(record, info)
        assertEquals(uid, services.uidForLaunchToken(record.token))
        assertEquals(-1, services.uidForLaunchToken("unknown"))
        profile(0, 10)
        assertEquals(-1, services.uidForLaunchToken(record.token))
        profile(0, 0)
        services.removeProfileServices(name, 0)
        assertEquals(-1, services.uidForLaunchToken(record.token))
        assertEquals("exit 0", services.getUserServiceStartCmd(
            record, "key", record.token, name, "Service", null, uid, false, false,
        ))
    }

    @Test
    fun `an invalid replacement cannot partially activate an enrollment`() {
        assertFailsWith<IllegalArgumentException> { manager.replaceRuntimeSigners(0, "$digest,invalid") }
        assertFalse(manager.runtimeSignerAllows(uid, true))
        manager.replaceRuntimeSigners(0, digest)
        assertFailsWith<IllegalArgumentException> { manager.replaceRuntimeSigners(0, "$digest,") }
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
