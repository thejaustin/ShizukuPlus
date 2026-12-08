package rikka.shizuku.server

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.hidden.compat.PackageManagerApis
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The grantRuntimePermission / revokeRuntimePermission transactions (10005 / 10006) let any
 * authorised client change another app's runtime permissions. Three things must stay out of reach:
 *
 *  - the Shizuku API permission itself, in any of its three spellings: handing it to another app is
 *    a silent grant of Shizuku access with no consent dialog, and taking it away would sign that app
 *    out behind the user's back;
 *  - any permission, when the user turned the caller's "appops" scope off, as the same scope already
 *    does for the permission manager's own binder.
 *
 * The manager grants the API permission through its own call, not through these transactions.
 */
class RuntimePermissionTransactionTest {

    private lateinit var service: ShizukuService

    @BeforeEach
    fun setup() {
        mockkStatic(PackageManagerApis::class)
        every { PackageManagerApis.getPackagesForUidNoThrow(APP_UID) } returns listOf(APP_PACKAGE)
        every { PackageManagerApis.getPackagesForUidNoThrow(neq(APP_UID)) } returns emptyList()

        val configManager = mockk<ShizukuConfigManager>(relaxed = true)
        val clientManager = ShizukuClientManager(configManager)
        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; the check under test needs only these fields.
        service = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        setField(ShizukuService::class.java, service, "clientManager", clientManager)
        setField(Service::class.java, service, "clientManager", clientManager)
        setField(ShizukuService::class.java, service, "managerAppId", MANAGER_UID)
        setField(ShizukuService::class.java, service, "secondaryManagerAppId", -1)
        // allocateInstance skips field initializers.
        setField(ShizukuService::class.java, service, "plusSettingsMap", ConcurrentHashMap<String, String>())
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `an ordinary permission is allowed when no scope rule applies`() {
        assertTrue(service.mayChangeRuntimePermission(APP_UID, ORDINARY_PERMISSION))
    }

    @Test
    fun `each spelling of the Shizuku API permission is refused`() {
        for (permission in listOf(ServerConstants.PERMISSION, ServerConstants.PERMISSION_LEGACY, ServerConstants.PERMISSION_ORIGINAL)) {
            assertFalse(service.mayChangeRuntimePermission(APP_UID, permission), "granting $permission")
        }
    }

    @Test
    fun `a permission whose name only resembles the API permission is not caught`() {
        assertTrue(service.mayChangeRuntimePermission(APP_UID, ServerConstants.PERMISSION + ".other"))
        assertTrue(service.mayChangeRuntimePermission(APP_UID, "x." + ServerConstants.PERMISSION))
    }

    @Test
    fun `a missing permission name is refused rather than passed on`() {
        assertFalse(service.mayChangeRuntimePermission(APP_UID, null))
        assertFalse(service.mayChangeRuntimePermission(APP_UID, ""))
    }

    @Test
    fun `an app whose appops scope is off cannot change any permission`() {
        setScopes("$APP_PACKAGE:appops")
        assertFalse(service.mayChangeRuntimePermission(APP_UID, ORDINARY_PERMISSION))
    }

    @Test
    fun `another scope being off does not block the transaction`() {
        setScopes("$APP_PACKAGE:package_manager|system_settings")
        assertTrue(service.mayChangeRuntimePermission(APP_UID, ORDINARY_PERMISSION))
    }

    @Test
    fun `a rule for a different package does not apply`() {
        setScopes("com.example.other:appops")
        assertTrue(service.mayChangeRuntimePermission(APP_UID, ORDINARY_PERMISSION))
    }

    @Test
    fun `the manager is never held to a scope`() {
        setScopes("$APP_PACKAGE:appops")
        assertEquals(true, service.mayChangeRuntimePermission(MANAGER_UID, ORDINARY_PERMISSION))
    }

    private fun setScopes(serialized: String) {
        val field = ShizukuService::class.java.getDeclaredField("plusSettingsMap")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(service) as MutableMap<String, String>)["per_app_disabled_scopes"] = serialized
    }

    private fun setField(owner: Class<*>, target: Any, name: String, value: Any) {
        val field = owner.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private companion object {
        const val APP_UID = 10_123
        const val APP_PACKAGE = "com.example.client"
        const val MANAGER_UID = 10_050
        const val ORDINARY_PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
    }
}
