package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.compat.InstalledPackagesCompat
import af.shizuku.common.util.OsUtils as CommonOsUtils
import android.content.pm.ApplicationInfo
import android.os.Binder
import android.os.Handler
import android.os.SystemProperties
import com.google.gson.Gson
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.UserManagerApis
import rikka.shizuku.server.ktx.workerHandler
import rikka.shizuku.server.util.OsUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The per-app scopes, the Binder Firewall switch and its blocked descriptors, and the two
 * "unrestricted" developer options lived only in the server's memory, filled when the manager
 * pushed them. A server started at boot or by the watchdog had none of them until the manager
 * connected and synced, so a scope-restricted or firewalled client that attached first got
 * unrestricted newProcess and transactRemote.
 *
 * They are now kept in the server's config file and read back before the server serves anyone.
 * Each test "restarts" by starting a second config manager and service from the last JSON the
 * first one wrote.
 */
class SecurityStatePersistenceTest {

    /** The config file: what the next start reads. Null is a device with no file yet. */
    private var file: String? = null
    private var writeCount = 0
    private lateinit var handler: Handler
    private var callingUid = MANAGER_UID

    @BeforeEach
    fun setup() {
        mockkStatic(Binder::class)
        every { Binder.getCallingUid() } answers { callingUid }
        every { Binder.getCallingPid() } returns PID
        mockkStatic(OsUtils::class, CommonOsUtils::class)
        every { OsUtils.getUid() } returns 2000
        every { CommonOsUtils.getUid() } returns 2000

        mockkStatic(PackageManagerApis::class, UserManagerApis::class, InstalledPackagesCompat::class, Android17Compat::class)
        every { PackageManagerApis.getPackagesForUidNoThrow(any()) } returns emptyList()
        every { PackageManagerApis.getPackagesForUidNoThrow(APP_UID) } returns listOf(APP_PACKAGE)
        every { PackageManagerApis.getPackagesForUidNoThrow(MANAGER_UID) } returns listOf(MANAGER_PACKAGE)
        // No installed list is read, so start-up leaves the stored grants alone and writes nothing.
        every { UserManagerApis.getUserIdsNoThrow() } returns listOf(0)
        every { InstalledPackagesCompat.getInstalledPackagesNoThrow(any(), any()) } returns emptyList()
        every { Android17Compat.getApplicationInfo(any(), any(), any()) } returns null

        handler = mockk(relaxed = true)
        mockkStatic("rikka.shizuku.server.ktx.HandlerKt")
        every { workerHandler } returns handler

        mockkStatic(ShizukuConfigManager::class)
        every { ShizukuConfigManager.load() } answers {
            file?.let { Gson().fromJson(it, ShizukuConfig::class.java) } ?: ShizukuConfig()
        }
        every { ShizukuConfigManager.writeJson(any()) } answers {
            file = firstArg()
            writeCount++
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    // ── what a restarted server enforces before the manager has synced ──

    @Test
    fun `a scope-restricted client is still restricted after a restart`() {
        val first = start()
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:package_manager")
        first.config.flushPendingWrite()

        val second = start()

        callingUid = APP_UID
        assertThrows<SecurityException> { second.service.newProcess(arrayOf("dumpsys", "package"), null, null) }
        assertTrue(blocked(second.service, APP_UID, "android.content.pm.IPackageManager", 1))
        // Service.transactRemote asks this before it looks at the call at all.
        assertTrue(second.service.checkPlusFeatureEnabled("binder_firewall"))
    }

    @Test
    fun `the binder firewall and its blocked descriptors are still on after a restart`() {
        val first = start()
        first.service.updatePlusFeatureEnabled("binder_firewall", true)
        first.service.setPlusSetting("firewall_blocked_descriptors", "android.os.IVibratorService, android.app.INotificationManager")
        first.config.flushPendingWrite()

        val second = start()

        assertTrue(second.service.checkPlusFeatureEnabled("binder_firewall"))
        assertTrue(blocked(second.service, APP_UID, "android.app.INotificationManager", 3))
        assertFalse(blocked(second.service, APP_UID, "android.os.IBatteryStats", 3))
    }

    @Test
    fun `the unrestricted options come back as the user left them`() {
        val first = start()
        first.service.updatePlusFeatureEnabled("unrestricted_app_data", true)
        first.service.updatePlusFeatureEnabled("unrestricted_personal_data", true)
        first.service.updatePlusFeatureEnabled("unrestricted_personal_data", false)
        first.config.flushPendingWrite()

        val second = start()

        assertEquals(mapOf("unrestricted_app_data" to true, "unrestricted_personal_data" to false), second.config.securityFeatures)
        assertTrue(second.service.checkPlusFeatureEnabled("unrestricted_app_data"))
        assertFalse(second.service.checkPlusFeatureEnabled("unrestricted_personal_data"))
    }

    @Test
    fun `a flag pushed with the _enabled suffix is stored under the name the server checks`() {
        val first = start()
        first.service.updatePlusFeatureEnabled("binder_firewall_enabled", true)
        first.service.setPlusSetting("firewall_blocked_descriptors", FIREWALLED)
        first.config.flushPendingWrite()

        val second = start()

        assertEquals(mapOf("binder_firewall" to true), second.config.securityFeatures)
        assertTrue(blocked(second.service, APP_UID, FIREWALLED, 3))
    }

    @Test
    fun `temporary firewall override relaxes live enforcement without overwriting the saved switch across restart`() {
        val first = start()
        // User has firewall ON, but is temporarily on a trusted network so effective state is OFF.
        first.service.updatePlusFeatureEnabled("binder_firewall_persistent", true)
        first.service.updatePlusFeatureEnabled("binder_firewall", false)
        first.service.setPlusSetting("firewall_blocked_descriptors", FIREWALLED)
        first.config.flushPendingWrite()

        assertFalse(first.service.checkPlusFeatureEnabled("binder_firewall"))
        assertFalse(blocked(first.service, APP_UID, FIREWALLED, 3))

        // After restart, the server restores the user's persistent switch (ON), not the temporary override.
        val second = start()
        assertTrue(second.service.checkPlusFeatureEnabled("binder_firewall"))
        assertTrue(blocked(second.service, APP_UID, FIREWALLED, 3))
    }

    @Test
    fun `temporary foreground block profile does not leave firewall forced on after restart`() {
        val first = start()
        // User has firewall OFF, but a foreground app profile temporarily forces effective state ON.
        first.service.updatePlusFeatureEnabled("binder_firewall_persistent", false)
        first.service.updatePlusFeatureEnabled("binder_firewall", true)
        first.service.setPlusSetting("firewall_blocked_descriptors", FIREWALLED)
        first.config.flushPendingWrite()

        assertTrue(first.service.checkPlusFeatureEnabled("binder_firewall"))
        assertTrue(blocked(first.service, APP_UID, FIREWALLED, 3))

        val second = start()
        assertFalse(second.service.checkPlusFeatureEnabled("binder_firewall"))
        assertFalse(blocked(second.service, APP_UID, FIREWALLED, 3))
    }

    @Test
    fun `a manager copy in a clone profile can't overwrite the settings`() {
        val first = start()
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:package_manager")
        first.service.updatePlusFeatureEnabled("binder_firewall", true)

        mockkStatic(SystemProperties::class)
        every { SystemProperties.get("ro.fw.mu.headless_system_user") } returns ""
        callingUid = 999 * 100_000 + MANAGER_UID
        first.service.setPlusSetting("per_app_disabled_scopes", "")
        first.service.updatePlusFeatureEnabled("binder_firewall", false)

        assertTrue(blocked(first.service, APP_UID, "android.content.pm.IPackageManager", 1))
        assertTrue(first.service.checkPlusFeatureEnabled("binder_firewall"))
        assertEquals(mapOf("binder_firewall" to true), first.config.securityFeatures)
    }

    @Test
    fun `with a headless system user every copy's settings count`() {
        val first = start()
        mockkStatic(SystemProperties::class)
        every { SystemProperties.get("ro.fw.mu.headless_system_user") } returns "true"
        callingUid = 10 * 100_000 + MANAGER_UID
        first.service.updatePlusFeatureEnabled("binder_firewall", true)
        assertTrue(first.service.checkPlusFeatureEnabled("binder_firewall"))
    }

    // ── the manager's later push wins, and is stored ──

    @Test
    fun `the manager's push after a restart overwrites what was stored, in memory and on disk`() {
        val first = start()
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:package_manager")
        first.service.updatePlusFeatureEnabled("binder_firewall", true)
        first.service.setPlusSetting("firewall_blocked_descriptors", FIREWALLED)
        first.config.flushPendingWrite()

        val second = start()
        assertTrue(blocked(second.service, APP_UID, FIREWALLED, 3))
        second.service.setPlusSetting("per_app_disabled_scopes", "")
        second.service.updatePlusFeatureEnabled("binder_firewall", false)
        assertFalse(blocked(second.service, APP_UID, "android.content.pm.IPackageManager", 1))
        assertFalse(second.service.checkPlusFeatureEnabled("binder_firewall"))
        second.config.flushPendingWrite()

        val third = start()
        assertFalse(blocked(third.service, APP_UID, "android.content.pm.IPackageManager", 1))
        assertFalse(blocked(third.service, APP_UID, FIREWALLED, 3))
        assertFalse(third.service.checkPlusFeatureEnabled("binder_firewall"))
    }

    @Test
    fun `a change is posted to be written at once, and a push of the same value writes nothing`() {
        val first = start()
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:appops")
        verify(exactly = 1) { handler.post(any()) }
        verify(exactly = 0) { handler.postDelayed(any(), any()) }
        first.config.flushPendingWrite()
        assertEquals(1, writeCount)
        first.service.updatePlusFeatureEnabled("binder_firewall", false)
        first.config.flushPendingWrite()
        assertEquals(2, writeCount)

        // The manager pushes every setting again each time it connects.
        clearMocks(handler, answers = false)
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:appops")
        first.service.updatePlusFeatureEnabled("binder_firewall", false)
        first.config.flushPendingWrite()
        verify(exactly = 0) { handler.post(any()) }
        assertEquals(2, writeCount)
    }

    // ── only the manager writes, and only these keys are stored ──

    @Test
    fun `a client cannot change the stored state`() {
        val first = start()
        first.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:shell")
        first.config.flushPendingWrite()

        callingUid = APP_UID
        assertThrows<SecurityException> { first.service.setPlusSetting("per_app_disabled_scopes", "") }
        assertThrows<SecurityException> { first.service.updatePlusFeatureEnabled("unrestricted_app_data", true) }
        first.config.flushPendingWrite()

        val second = start()
        assertEquals(mapOf("per_app_disabled_scopes" to "$APP_PACKAGE:shell"), second.config.securitySettings)
        assertEquals(emptyMap(), second.config.securityFeatures)
    }

    @Test
    fun `other settings and flags are not written to the config file`() {
        val first = start()
        first.service.setPlusSetting("custom_su_path", "/sbin/su")
        first.service.setPlusSetting("shadow_hidden_packages", "com.example.hidden")
        first.service.updatePlusFeatureEnabled("su_bridge", true)
        first.config.flushPendingWrite()

        assertEquals(0, writeCount)
        val second = start()
        assertEquals(emptyMap(), second.config.securitySettings)
        assertEquals(emptyMap(), second.config.securityFeatures)
        assertNull(second.service.getPlusSetting("custom_su_path"))
    }

    // ── the file format ──

    @Test
    fun `a config file written before these fields existed loads, with nothing restricted`() {
        file = """{"version":2,"packages":[{"uid":$APP_UID,"flags":2,"packages":["$APP_PACKAGE"]}],""" +
            """"permGrantMigrationDone":true,"autoGrantedPermissions":["a|b"]}"""

        val started = start()

        assertEquals(emptyMap(), started.config.securitySettings)
        assertEquals(emptyMap(), started.config.securityFeatures)
        assertTrue(started.config.isPermGrantMigrationDone)
        assertEquals(setOf("a|b"), started.config.autoGrantedPermissions)
        assertFalse(blocked(started.service, APP_UID, "android.content.pm.IPackageManager", 1))
        assertFalse(started.service.checkPlusFeatureEnabled("binder_firewall"))
    }

    @Test
    fun `the new fields are added to the file without disturbing the old ones`() {
        file = """{"version":2,"packages":[{"uid":$APP_UID,"flags":2,"packages":["$APP_PACKAGE"]}],""" +
            """"permGrantMigrationDone":true,"autoGrantedPermissions":["a|b"]}"""
        val started = start()
        started.service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:appops")
        started.service.updatePlusFeatureEnabled("binder_firewall", true)
        started.config.flushPendingWrite()

        // What a build without the fields reads: it ignores them and keeps the rest.
        val written = Gson().fromJson(file, Map::class.java)
        assertEquals(2.0, written["version"])
        assertEquals(true, written["permGrantMigrationDone"])
        assertEquals(listOf("a|b"), written["autoGrantedPermissions"])
        assertEquals(1, (written["packages"] as List<*>).size)
        assertEquals(mapOf("per_app_disabled_scopes" to "$APP_PACKAGE:appops"), written["securitySettings"])
        assertEquals(mapOf("binder_firewall" to true), written["securityFeatures"])
    }

    @Test
    fun `a key the server does not store is ignored when found in the file`() {
        file = """{"version":2,"packages":[],"securityFeatures":{"su_bridge":true,"binder_firewall":true},""" +
            """"securitySettings":{"custom_su_path":"/x","per_app_disabled_scopes":"$APP_PACKAGE:shell"}}"""

        val started = start()

        assertTrue(started.service.checkPlusFeatureEnabled("binder_firewall"))
        assertFalse(started.service.checkPlusFeatureEnabled("su_bridge"))
        assertNull(started.service.getPlusSetting("custom_su_path"))
        assertEquals("$APP_PACKAGE:shell", started.service.getPlusSetting("per_app_disabled_scopes"))
    }

    /** isBinderCallBlocked is protected: what Service.transactRemote asks for each call. */
    private fun blocked(service: ShizukuService, uid: Int, descriptor: String, code: Int): Boolean {
        val method = ShizukuService::class.java.getDeclaredMethod(
            "isBinderCallBlocked", Int::class.javaPrimitiveType, String::class.java, Int::class.javaPrimitiveType,
        )
        method.isAccessible = true
        return try {
            method.invoke(service, uid, descriptor, code) as Boolean
        } catch (e: java.lang.reflect.InvocationTargetException) {
            // A per-app scope refusal throws its own message instead of returning true.
            if (e.cause is SecurityException) true else throw e
        }
    }

    private class Started(val service: ShizukuService, val config: ShizukuConfigManager)

    /** A server start: the config is read from [file], and the stored security state applied. */
    private fun start(): Started {
        val config = ShizukuConfigManager()
        val clientManager = ShizukuClientManager(config)
        clientManager.addClient(APP_UID, PID, mockk(relaxed = true), APP_PACKAGE, 13).allowed = true
        clientManager.addClient(MANAGER_UID, PID, mockk(relaxed = true), MANAGER_PACKAGE, 13).allowed = true

        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; it calls loadSecurityState first thing.
        val service = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        fun set(owner: Class<*>, name: String, value: Any) {
            val field = owner.getDeclaredField(name)
            field.isAccessible = true
            field.set(service, value)
        }
        set(ShizukuService::class.java, "clientManager", clientManager)
        set(Service::class.java, "clientManager", clientManager)
        set(ShizukuService::class.java, "configManager", config)
        set(Service::class.java, "configManager", config)
        set(Service::class.java, "userServiceManager", mockk<ShizukuUserServiceManager>(relaxed = true))
        set(ShizukuService::class.java, "managerAppId", MANAGER_UID)
        set(ShizukuService::class.java, "secondaryManagerAppId", -1)
        // allocateInstance skips field initializers.
        set(ShizukuService::class.java, "plusSettingsMap", ConcurrentHashMap<String, String>())
        set(ShizukuService::class.java, "featureEnabledMap", ConcurrentHashMap<String, Boolean>())
        service.loadSecurityState(config)
        return Started(service, config)
    }

    private companion object {
        const val APP_UID = 10_123
        const val APP_PACKAGE = "com.example.client"
        const val MANAGER_UID = 10_050
        const val MANAGER_PACKAGE = "com.example.manager"
        const val PID = 4321
        // Power-action codes come from the framework stub, which the JVM test host lacks, so the
        // firewall on/off switch is checked through a descriptor rule instead.
        const val FIREWALLED = "android.app.INotificationManager"
    }
}
