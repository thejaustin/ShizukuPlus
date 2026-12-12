package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * The Shizuku API permission is what authorises a client, so the sub-binder grant and revoke
 * calls must refuse it in every spelling, as transactions 10005/10006 do.
 */
class ApiPermissionRouteTest {
    private val apiPermissions = listOf(
        ServerConstants.PERMISSION,
        ServerConstants.PERMISSION_LEGACY,
        ServerConstants.PERMISSION_ORIGINAL,
    )

    @Before
    fun setUp() {
        mockkStatic(Android17Compat::class)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `PackageGovernorPlus refuses to grant or revoke the API permission`() {
        val impl = PackageGovernorPlusImpl { true }
        for (p in apiPermissions) {
            assertFalse(impl.grantPermission("com.other.app", p))
            assertFalse(impl.revokePermission("com.other.app", p))
        }
        verify(exactly = 0) { Android17Compat.grantRuntimePermission(any(), any(), any()) }
        verify(exactly = 0) { Android17Compat.revokeRuntimePermission(any(), any(), any()) }
    }

    @Test
    fun `BackupRestorePlus refuses to grant or revoke the API permission`() {
        val impl = BackupRestorePlusImpl { true }
        for (p in apiPermissions) {
            assertFalse(impl.grantRuntimePermission("com.other.app", p))
            assertFalse(impl.revokeRuntimePermission("com.other.app", p))
        }
        verify(exactly = 0) { Android17Compat.grantRuntimePermission(any(), any(), any()) }
        verify(exactly = 0) { Android17Compat.revokeRuntimePermission(any(), any(), any()) }
    }
}
