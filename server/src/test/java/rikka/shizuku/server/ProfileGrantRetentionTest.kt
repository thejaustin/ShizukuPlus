package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.compat.InstalledPackagesCompat
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Handler
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.hidden.compat.PackageManagerApis
import rikka.shizuku.server.ktx.workerHandler
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What start-up does with the saved decisions of a client in a work profile or secondary user
 * (#728). The decisions are per uid, so the owner's client and the profile's copy of the same app
 * are two independent entries; neither start-up nor a user list that only names user 0 may grant,
 * deny or drop the other's, and only a uid that no longer exists loses its entry.
 */
class ProfileGrantRetentionTest {

    private val stored = ShizukuConfig()
    private var installedOwner: List<PackageInfo> = emptyList()
    private var installedProfile: List<PackageInfo> = emptyList()
    private val writes = mutableListOf<ShizukuConfig>()
    private val gone = mutableSetOf<Int>()

    @BeforeEach
    fun setup() {
        mockkStatic(
            ShizukuConfigManager::class, InstalledPackagesCompat::class, UserListCompat::class,
            PackageManagerApis::class, Android17Compat::class,
        )
        val handler = mockk<Handler>(relaxed = true)
        mockkStatic("rikka.shizuku.server.ktx.HandlerKt")
        every { workerHandler } returns handler
        every { ShizukuConfigManager.load() } returns stored
        every { ShizukuConfigManager.writeJson(any()) } answers { }
        every { InstalledPackagesCompat.getInstalledPackagesNoThrow(any(), 0) } answers { installedOwner }
        every { InstalledPackagesCompat.getInstalledPackagesNoThrow(any(), PROFILE) } answers { installedProfile }
        every { PackageManagerApis.getPackagesForUidNoThrow(any()) } answers {
            val uid = firstArg<Int>()
            if (uid in gone) emptyList() else listOf(packageOf(uid))
        }
        // The throwing lookup that confirms a uid is gone (this branch asks it after the user's list).
        every { PackageManagerApis.getPackagesForUid(any()) } answers {
            val uid = firstArg<Int>()
            if (uid in gone) emptyArray() else arrayOf(packageOf(uid))
        }
        every { Android17Compat.checkPermission(any<String>(), any<Int>()) } returns PackageManager.PERMISSION_DENIED

        installedOwner = listOf(holder(OWNER_UID))
        installedProfile = listOf(holder(PROFILE_UID))
    }

    @AfterEach
    fun teardown() {
        unmockkAll()
    }

    @Test
    fun `both users listed keeps each uid's own decision`() {
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0, PROFILE)
        store(OWNER_UID, ConfigManager.FLAG_ALLOWED)
        store(PROFILE_UID, ConfigManager.FLAG_DENIED)

        ShizukuConfigManager()

        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(OWNER_UID))
        assertEquals(ConfigManager.FLAG_DENIED, flagsOf(PROFILE_UID))
    }

    @Test
    fun `a user list that only names user 0 keeps the profile's saved allow and deny`() {
        // What the server saw on a framework whose user list could not be read: [0] only.
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0)
        store(OWNER_UID, ConfigManager.FLAG_DENIED)
        store(PROFILE_UID, ConfigManager.FLAG_ALLOWED)
        val secondProfileUid = PROFILE_UID + 1
        store(secondProfileUid, ConfigManager.FLAG_DENIED)

        ShizukuConfigManager()

        assertEquals(ConfigManager.FLAG_DENIED, flagsOf(OWNER_UID), "the owner's deny changed")
        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(PROFILE_UID), "the profile's allow was dropped or changed")
        assertEquals(ConfigManager.FLAG_DENIED, flagsOf(secondProfileUid), "the profile's deny was dropped or changed")
    }

    @Test
    fun `a profile client that holds the permission but was never decided is not granted by start-up`() {
        // Start-up records a package as allowed only where the OS says the uid holds the permission.
        // A profile uid without it stays undecided, whatever the user list says.
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0, PROFILE)
        installedOwner = listOf(holder(OWNER_UID, ServerConstants.PERMISSION))
        installedProfile = listOf(holder(PROFILE_UID, ServerConstants.PERMISSION))
        every { Android17Compat.checkPermission(ServerConstants.PERMISSION, OWNER_UID) } returns PackageManager.PERMISSION_GRANTED

        ShizukuConfigManager()

        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(OWNER_UID))
        assertNull(flagsOf(PROFILE_UID), "start-up decided for a client the user never allowed")
    }

    @Test
    fun `a uid that no longer exists loses its entry and the others keep theirs`() {
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0, PROFILE)
        store(OWNER_UID, ConfigManager.FLAG_ALLOWED)
        store(PROFILE_UID, ConfigManager.FLAG_ALLOWED)
        // The profile's list answered (another package is listed) but its uid has no packages left.
        // An empty list would mean the read did not answer, and this branch then keeps the entries.
        installedProfile = listOf(holder(PROFILE_UID + 1))
        gone += PROFILE_UID

        ShizukuConfigManager()

        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(OWNER_UID))
        assertNull(flagsOf(PROFILE_UID))
    }

    @Test
    fun `an app that holds the undefined legacy permission is not allowed by start-up in any user`() {
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0, PROFILE)
        installedOwner = listOf(holder(OWNER_UID, ServerConstants.PERMISSION_LEGACY))
        installedProfile = listOf(holder(PROFILE_UID, ServerConstants.PERMISSION_LEGACY))
        every { Android17Compat.checkPermission(ServerConstants.PERMISSION_LEGACY, any<Int>()) } returns PackageManager.PERMISSION_GRANTED

        ShizukuConfigManager()
        assertNull(flagsOf(OWNER_UID), "start-up allowed an owner app on a permission nobody defines")
        assertNull(flagsOf(PROFILE_UID), "start-up allowed a profile app on a permission nobody defines")
    }

    @Test
    fun `an OS grant of a permission no trusted package defines is not an allow in any user`() {
        every { UserListCompat.getUserIdsNoThrow() } returns listOf(0, PROFILE)
        installedOwner = listOf(holder(OWNER_UID, ServerConstants.PERMISSION))
        installedProfile = listOf(holder(PROFILE_UID, ServerConstants.PERMISSION))
        every { Android17Compat.checkPermission(ServerConstants.PERMISSION, any<Int>()) } returns PackageManager.PERMISSION_GRANTED

        ShizukuConfigManager({ false }, { false })
        assertNull(flagsOf(OWNER_UID))
        assertNull(flagsOf(PROFILE_UID))

        // Where a trusted package does define it, the same grant is the user's allow, per uid.
        ShizukuConfigManager({ false }, { it == ServerConstants.PERMISSION })
        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(OWNER_UID))
        assertEquals(ConfigManager.FLAG_ALLOWED, flagsOf(PROFILE_UID))
    }

    private fun store(uid: Int, flags: Int) {
        stored.packages.add(ShizukuConfig.PackageEntry(uid, flags).apply { packages.add(packageOf(uid)) })
    }

    private fun holder(uid: Int, permission: String? = null) = PackageInfo().apply {
        packageName = packageOf(uid)
        applicationInfo = ApplicationInfo().apply { this.uid = uid }
        requestedPermissions = permission?.let { arrayOf(it) }
    }

    private fun packageOf(uid: Int) = "com.example.app$uid"

    private fun flagsOf(uid: Int): Int? =
        stored.packages.firstOrNull { it.uid == uid }?.flags?.and(ConfigManager.MASK_PERMISSION)

    private companion object {
        const val PROFILE = 10
        const val OWNER_UID = 10_123
        const val PROFILE_UID = 1_010_123
    }
}
