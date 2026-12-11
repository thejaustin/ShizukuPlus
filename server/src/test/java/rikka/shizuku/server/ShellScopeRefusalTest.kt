package rikka.shizuku.server

import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.OsUtils as CommonOsUtils
import android.content.pm.ApplicationInfo
import android.os.Binder
import android.os.Parcel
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
import rikka.shizuku.server.util.OsUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The tool scopes (package_manager, activity_manager, appops, system_settings) used to be
 * enforced on newProcess by reading the command line for the words pm, am, appops and settings.
 * A command line cannot be read that way: `cmd package`, `content`, `dumpsys`, `wm`,
 * `device_config`, a glob, a brace expansion or a script file all reach the same services
 * without any of those words. So an app with any tool scope off gets no shell at all: not
 * newProcess, not rish, not a user service.
 */
class ShellScopeRefusalTest {

    private lateinit var service: ShizukuService
    private lateinit var userServiceManager: ShizukuUserServiceManager
    @Volatile
    private var callingUid = APP_UID

    @BeforeEach
    fun setup() {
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
        every { Android17Compat.getApplicationInfo(any(), any(), any()) } returns null

        val configManager = mockk<ShizukuConfigManager>(relaxed = true)
        val clientManager = ShizukuClientManager(configManager)
        clientManager.addClient(APP_UID, PID, mockk(relaxed = true), APP_PACKAGE, 13).allowed = true
        clientManager.addClient(MANAGER_UID, PID, mockk(relaxed = true), MANAGER_PACKAGE, 13).allowed = true
        userServiceManager = mockk(relaxed = true)

        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; the calls under test need only these fields.
        service = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        setField(ShizukuService::class.java, "clientManager", clientManager)
        setField(Service::class.java, "clientManager", clientManager)
        setField(ShizukuService::class.java, "configManager", configManager)
        setField(Service::class.java, "userServiceManager", userServiceManager)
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

    // ── newProcess ──

    @Test
    fun `with any one tool scope off, commands the word matcher let through are refused`() {
        for (scope in TOOL_SCOPES) {
            setScopes("$APP_PACKAGE:$scope")
            for (cmd in UNMATCHED_COMMANDS) {
                val e = assertThrows<SecurityException>("$scope off: ${cmd.joinToString(" ")}") {
                    service.newProcess(cmd, null, null)
                }
                assertTrue(e.message!!.startsWith("Permission denied"), e.message)
                assertTrue(scope in e.message!!, e.message)
            }
        }
    }

    @Test
    fun `a harmless command is refused too, since no command line can be vouched for`() {
        setScopes("$APP_PACKAGE:appops")
        assertThrows<SecurityException> { service.newProcess(arrayOf("ls", "/sdcard"), null, null) }
    }

    @Test
    fun `the shell scope still refuses on its own`() {
        setScopes("$APP_PACKAGE:shell")
        assertThrows<SecurityException> { service.newProcess(arrayOf("dumpsys", "package"), null, null) }
    }

    @Test
    fun `a rule for another package does not refuse this one`() {
        setScopes("com.example.other:package_manager|appops;$APP_PACKAGE:")
        assertNotRefused { service.newProcess(arrayOf("dumpsys", "package"), null, null) }
    }

    @Test
    fun `with no rule at all the command goes ahead`() {
        assertNotRefused { service.newProcess(arrayOf("dumpsys", "package"), null, null) }
    }

    @Test
    fun `the manager is never held to a scope`() {
        setScopes("$MANAGER_PACKAGE:package_manager|shell")
        callingUid = MANAGER_UID
        assertNotRefused { service.newProcess(arrayOf("dumpsys", "package"), null, null) }
    }

    // ── rish: an interactive shell, the same thing by another transaction ──

    @Test
    fun `rish createHost is refused with a tool scope off`() {
        setScopes("$APP_PACKAGE:system_settings")
        val e = assertThrows<SecurityException> {
            service.onTransact(RISH_CREATE_HOST, mockk<Parcel>(relaxed = true), mockk<Parcel>(relaxed = true), 0)
        }
        assertTrue(e.message!!.startsWith("Permission denied"), e.message)
    }

    // ── user services: the app's own code running with Shizuku+'s access ──

    @Test
    fun `turning a scope off stops the user services that app already started`() {
        callingUid = MANAGER_UID
        service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:activity_manager;com.example.other:")
        verify { userServiceManager.removeUserServicesForPackage(APP_PACKAGE) }
        verify(exactly = 0) { userServiceManager.removeUserServicesForPackage("com.example.other") }
    }

    @Test
    fun `scope disable and addUserService share a critical section so a racing start cannot slip past stop`() {
        val enteredStop = CountDownLatch(1)
        val allowStopFinish = CountDownLatch(1)
        every { userServiceManager.removeUserServicesForPackage(APP_PACKAGE) } answers {
            enteredStop.countDown()
            assertTrue(allowStopFinish.await(5, TimeUnit.SECONDS))
        }

        val realManager = service.onCreateUserServiceManager()
        val scopeThread = Thread {
            callingUid = MANAGER_UID
            service.setPlusSetting("per_app_disabled_scopes", "$APP_PACKAGE:package_manager")
        }
        scopeThread.start()
        assertTrue(enteredStop.await(5, TimeUnit.SECONDS), "setPlusSetting should reach stop while holding lock")

        val caught = AtomicReference<Throwable?>()
        val startThread = Thread {
            try {
                // While setPlusSetting holds userServiceScopeLock, addUserService blocks and then
                // observes the newly stored disabled scope rather than registering past the stop.
                callingUid = APP_UID
                realManager.addUserService(mockk(relaxed = true), mockk(relaxed = true), 13)
            } catch (t: Throwable) {
                caught.set(t)
            }
        }
        startThread.start()
        // Brief pause while lock is held: startThread must still be blocked on scopeLock.
        Thread.sleep(50)
        assertTrue(startThread.isAlive, "addUserService must wait while scope change holds scopeLock")

        allowStopFinish.countDown()
        scopeThread.join(5_000)
        startThread.join(5_000)

        assertTrue(caught.get() is SecurityException, "racing addUserService must be refused, got: ${caught.get()}")
    }

    @Test
    fun `scope lock is the same object before instance fields are initialized`() {
        // Service() builds the user service manager before ShizukuService's field initializers
        // run; allocateInstance reproduces that state (no constructor, no field initializers).
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        val uninitialized = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        assertTrue(uninitialized.userServiceScopeLock() === service.userServiceScopeLock())
        assertTrue(uninitialized.userServiceScopeLock() !== uninitialized)
    }

    /** The command may fail to start on the test host; only a scope refusal fails the test. */
    private fun assertNotRefused(block: () -> Unit) {
        try {
            block()
        } catch (e: SecurityException) {
            fail("refused: ${e.message}")
        } catch (_: Throwable) {
        }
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

        /** RishConfig.init(…, 30000) in Service; createHost is the first rish transaction. */
        const val RISH_CREATE_HOST = 30000

        val TOOL_SCOPES = listOf("package_manager", "activity_manager", "appops", "system_settings")

        /** None of these was matched to a scope, or flagged as uncheckable, by the old matcher. */
        val UNMATCHED_COMMANDS = listOf(
            arrayOf("sh", "-c", "/system/bin/p? list packages"),
            arrayOf("sh", "-c", "/system/bin/{pm,} list packages"),
            arrayOf("cmd", "role", "add-role-holder", "android.app.role.BROWSER", "com.example"),
            arrayOf("cmd", "device_config", "put", "privacy", "x", "1"),
            arrayOf("content", "insert", "--uri", "content://settings/secure", "--bind", "name:s:x"),
            arrayOf("dumpsys", "package", "com.example"),
            arrayOf("wm", "size", "1x1"),
            arrayOf("device_config", "put", "privacy", "x", "1"),
            arrayOf("/data/local/tmp/script.sh"),
            arrayOf("app_process", "/system/bin", "com.android.commands.pm.Pm"),
        )
    }
}
