package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.OsUtils as CommonOsUtils
import android.content.pm.ApplicationInfo
import android.os.Binder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.hidden.compat.PackageManagerApis
import rikka.shizuku.server.util.OsUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * elevateApp() and the SU Bridge's SELinux mapping (setenforce / chcon / restorecon) give the
 * calling app WRITE_SECURE_SETTINGS, DUMP and seven AppOps. Both ignored the per-app API scopes
 * (#645): an app whose "appops" scope the user had turned off could still elevate itself, which
 * is the very thing that scope takes away everywhere else.
 */
class ElevationScopeTest {

    private lateinit var service: ShizukuService
    private lateinit var clientManager: ShizukuClientManager
    private var callingUid = APP_UID
    private val granted = mutableListOf<String>()

    @BeforeEach
    fun setup() {
        mockkStatic(ManagerFlavours::class)
        every { ManagerFlavours.primary() } returns ApplicationInfo().apply { uid = MANAGER_UID }

        mockkStatic(Binder::class)
        every { Binder.getCallingUid() } answers { callingUid }
        every { Binder.getCallingPid() } returns PID

        mockkStatic(OsUtils::class, CommonOsUtils::class)
        every { OsUtils.getUid() } returns 2000
        every { CommonOsUtils.getUid() } returns 2000

        mockkStatic(PackageManagerApis::class)
        every { PackageManagerApis.getPackagesForUidNoThrow(any()) } returns emptyList()
        every { PackageManagerApis.getPackagesForUidNoThrow(APP_UID) } returns listOf(APP_PACKAGE)
        every { PackageManagerApis.getPackagesForUidNoThrow(MANAGER_UID) } returns listOf(MANAGER_PACKAGE)

        mockkStatic(Android17Compat::class)
        every { Android17Compat.getApplicationInfo(APP_PACKAGE, any(), any()) } returns ApplicationInfo().apply { uid = APP_UID }
        every { Android17Compat.grantRuntimePermission(any(), any(), any()) } answers {
            granted += "${firstArg<String>()} ${secondArg<String>()}"
        }

        val configManager = mockk<ShizukuConfigManager>(relaxed = true)
        clientManager = ShizukuClientManager(configManager)
        clientManager.addClient(APP_UID, PID, mockk(relaxed = true), APP_PACKAGE, 13).allowed = true
        clientManager.addClient(MANAGER_UID, PID, mockk(relaxed = true), MANAGER_PACKAGE, 13).allowed = true

        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; the calls under test need only these fields.
        service = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        setField(ShizukuService::class.java, "clientManager", clientManager)
        setField(Service::class.java, "clientManager", clientManager)
        setField(ShizukuService::class.java, "managerAppId", MANAGER_UID)
        setField(ShizukuService::class.java, "secondaryManagerAppId", -1)
        // allocateInstance skips field initializers.
        setField(ShizukuService::class.java, "plusSettingsMap", ConcurrentHashMap<String, String>())
        setField(ShizukuService::class.java, "featureEnabledMap", ConcurrentHashMap<String, Boolean>())
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    // ── elevateApp, end to end ──

    @Test
    fun `an app with no scope rule elevates its own package`() {
        service.elevateApp(APP_PACKAGE)
        assertEquals(listOf("$APP_PACKAGE $WRITE_SECURE_SETTINGS", "$APP_PACKAGE $DUMP"), granted)
    }

    @Test
    fun `an app whose appops scope is off gets nothing from elevateApp`() {
        setScopes("$APP_PACKAGE:appops")
        service.elevateApp(APP_PACKAGE)
        assertEquals(emptyList(), granted)
    }

    @Test
    fun `an app whose system_settings scope is off is not handed WRITE_SECURE_SETTINGS`() {
        setScopes("$APP_PACKAGE:system_settings")
        service.elevateApp(APP_PACKAGE)
        assertEquals(listOf("$APP_PACKAGE $DUMP"), granted)
    }

    @Test
    fun `a rule for another package or another scope changes nothing`() {
        setScopes("com.example.other:appops;$APP_PACKAGE:shell|activity_manager")
        service.elevateApp(APP_PACKAGE)
        assertEquals(2, granted.size)
    }

    @Test
    fun `the manager elevates any package whatever that package's scopes say`() {
        callingUid = MANAGER_UID
        setScopes("$APP_PACKAGE:appops;$MANAGER_PACKAGE:appops")
        service.elevateApp(APP_PACKAGE)
        assertEquals(listOf("$APP_PACKAGE $WRITE_SECURE_SETTINGS", "$APP_PACKAGE $DUMP"), granted)
    }

    @Test
    fun `an app still cannot elevate another package`() {
        every { Android17Compat.getApplicationInfo("com.example.other", any(), any()) } returns ApplicationInfo().apply { uid = 10_999 }
        service.elevateApp("com.example.other")
        assertEquals(emptyList(), granted)
    }

    // ── what both entry points ask (the SU Bridge's SELinux mapping uses the same call) ──

    @Test
    fun `the SELinux mapping is refused for an app whose appops scope is off`() {
        setScopes("$APP_PACKAGE:appops")
        assertFalse(service.elevateWithinScopes(APP_PACKAGE, APP_UID, APP_UID, APP_PACKAGE))
        assertEquals(emptyList(), granted)
        // A caller that never attached is known only by its uid; the rule still finds it.
        assertFalse(service.elevateWithinScopes("unknown", APP_UID, APP_UID, "unknown"))
        assertEquals(emptyList(), granted)
    }

    @Test
    fun `with no rule the elevation is the full set`() {
        val elevation = assertNotNull(service.elevationFor(APP_UID, APP_PACKAGE))
        assertEquals(7, elevation.appOps.size)
        assertEquals(listOf(WRITE_SECURE_SETTINGS, DUMP), elevation.permissions.toList())
        assertTrue(service.elevateWithinScopes(APP_PACKAGE, APP_UID, APP_UID, APP_PACKAGE))
    }

    @Test
    fun `appops off means no elevation at all`() {
        setScopes("$APP_PACKAGE:appops")
        assertNull(service.elevationFor(APP_UID, APP_PACKAGE))
    }

    @Test
    fun `package_manager off leaves out the right to install packages`() {
        setScopes("$APP_PACKAGE:package_manager")
        val elevation = assertNotNull(service.elevationFor(APP_UID, APP_PACKAGE))
        assertFalse("android:request_install_packages" in elevation.appOps)
        assertEquals(6, elevation.appOps.size)
        assertEquals(listOf(WRITE_SECURE_SETTINGS, DUMP), elevation.permissions.toList())
    }

    @Test
    fun `system_settings off leaves out the settings ops and WRITE_SECURE_SETTINGS`() {
        setScopes("$APP_PACKAGE:system_settings")
        val elevation = assertNotNull(service.elevationFor(APP_UID, APP_PACKAGE))
        assertFalse("android:write_settings" in elevation.appOps)
        assertFalse("android:access_restricted_settings" in elevation.appOps)
        assertTrue("android:request_install_packages" in elevation.appOps)
        assertEquals(listOf(DUMP), elevation.permissions.toList())
    }

    @Test
    fun `the manager's own scopes never limit it`() {
        setScopes("$MANAGER_PACKAGE:appops|package_manager|system_settings")
        val elevation = assertNotNull(service.elevationFor(MANAGER_UID, MANAGER_PACKAGE))
        assertEquals(7, elevation.appOps.size)
        assertEquals(2, elevation.permissions.size)
    }

    private fun setScopes(serialized: String) {
        val field = ShizukuService::class.java.getDeclaredField("plusSettingsMap")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(service) as MutableMap<String, String>)["per_app_disabled_scopes"] = serialized
    }

    private fun setField(owner: Class<*>, name: String, value: Any) {
        val field = owner.getDeclaredField(name)
        field.isAccessible = true
        field.set(service, value)
    }

    private companion object {
        const val APP_UID = 10_123
        const val APP_PACKAGE = "com.example.client"
        const val MANAGER_UID = 10_050
        const val MANAGER_PACKAGE = "com.example.manager"
        const val PID = 4321
        const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
        const val DUMP = "android.permission.DUMP"
    }
}
