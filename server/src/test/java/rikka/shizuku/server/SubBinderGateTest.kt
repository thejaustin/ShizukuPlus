package rikka.shizuku.server

import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.os.Parcel
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import rikka.hidden.compat.PackageManagerApis
import java.util.concurrent.ConcurrentHashMap
import java.util.function.BooleanSupplier
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A client keeps a sub-binder once it has one, so the checks its getter makes (the per-app API
 * scope, the feature flag or developer option) have to be made again on every call. Otherwise
 * removing an app's scope or turning a feature off only stops apps that had not fetched the
 * binder yet.
 *
 * Two halves: [ShizukuService.isSubBinderAllowed] decides for a given caller, and every
 * implementation asks its supplier in onTransact before running anything.
 */
class SubBinderGateTest {

    private lateinit var service: ShizukuService

    @BeforeEach
    fun setup() {
        mockkStatic(ManagerFlavours::class)
        every { ManagerFlavours.primary() } returns ApplicationInfo().apply { uid = MANAGER_UID }

        mockkStatic(PackageManagerApis::class)
        every { PackageManagerApis.getPackagesForUidNoThrow(any()) } returns emptyList()
        every { PackageManagerApis.getPackagesForUidNoThrow(APP_UID) } returns listOf(APP_PACKAGE)
        every { PackageManagerApis.getPackagesForUidNoThrow(MANAGER_UID) } returns listOf(MANAGER_PACKAGE)

        val configManager = mockk<ShizukuConfigManager>(relaxed = true)
        val clientManager = ShizukuClientManager(configManager)
        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; the check under test needs only these fields.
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

    private val rules = listOf(
        ShizukuService.RULE_VIRTUAL_MACHINE_MANAGER, ShizukuService.RULE_STORAGE_PROXY, ShizukuService.RULE_AI_CORE,
        ShizukuService.RULE_WINDOW_MANAGER, ShizukuService.RULE_CONTINUITY_BRIDGE, ShizukuService.RULE_OVERLAY_MANAGER,
        ShizukuService.RULE_NETWORK_GOVERNOR, ShizukuService.RULE_ACTIVITY_MANAGER, ShizukuService.RULE_TASK_MANAGER,
        ShizukuService.RULE_STATUS_BAR_GOVERNOR, ShizukuService.RULE_PACKAGE_GOVERNOR, ShizukuService.RULE_DISPLAY_TUNER,
        ShizukuService.RULE_APK_PATCHER, ShizukuService.RULE_APP_INSPECTOR, ShizukuService.RULE_PRIVILEGED_DATA_SOURCE,
        ShizukuService.RULE_BACKUP_RESTORE, ShizukuService.RULE_DEVICE_CONTROL,
    )

    @Test
    fun `there is a rule for each of the seventeen sub-binders`() {
        assertEquals(17, rules.map { it.name }.toSet().size)
    }

    @Test
    fun `with its feature on and no scope rule every sub-binder is allowed`() {
        for (rule in rules) {
            enableFeatureOf(rule)
            assertTrue(allowed(rule, APP_UID), rule.name)
        }
    }

    @Test
    fun `turning the feature off refuses a third-party caller`() {
        for (rule in rules.filter { it.feature != null }) {
            setFeature(rule.feature, false)
            assertFalse(allowed(rule, APP_UID), rule.name)
        }
    }

    @Test
    fun `removing the app's scope refuses it even with the feature on`() {
        val scoped = rules.filter { it.scopes.isNotEmpty() }
        assertEquals(12, scoped.size)
        for (rule in scoped) {
            enableFeatureOf(rule)
            for (scope in rule.scopes) {
                setScopes("$APP_PACKAGE:$scope")
                assertFalse(allowed(rule, APP_UID), rule.name + " / " + scope)
                setScopes("com.example.other:$scope")
                assertTrue(allowed(rule, APP_UID), rule.name + " with a rule for another package")
            }
        }
    }

    @Test
    fun `the manager is never held to a scope`() {
        for (rule in rules.filter { it.scopes.isNotEmpty() }) {
            enableFeatureOf(rule)
            setScopes("$MANAGER_PACKAGE:${rule.scopes.joinToString("|")}")
            assertTrue(allowed(rule, MANAGER_UID), rule.name)
        }
    }

    @Test
    fun `the manager keeps AICore+ and the developer-option binders while they are off`() {
        val managerAlways = rules.filter { it.managerAlways }.map { it.name }.toSet()
        assertEquals(setOf("AICorePlus", "AppInspector", "PrivilegedDataSource", "BackupRestorePlus", "DeviceControlPlus"), managerAlways)
        for (rule in rules.filter { it.managerAlways }) {
            setFeature(rule.feature, false)
            assertTrue(allowed(rule, MANAGER_UID), rule.name)
            assertFalse(allowed(rule, APP_UID), rule.name)
        }
    }

    @Test
    fun `an ordinary feature that is off is off for the manager too, as in its getter`() {
        for (rule in rules.filter { it.feature != null && !it.managerAlways }) {
            setFeature(rule.feature, false)
            assertFalse(allowed(rule, MANAGER_UID), rule.name)
        }
    }

    @Test
    fun `every implementation asks on each call and refuses when the answer is no`() {
        val data = mockk<Parcel>(relaxed = true)
        val reply = mockk<Parcel>(relaxed = true)
        for ((name, create) in implementations()) {
            var asked = 0
            val binder = create { asked++; false }
            assertThrows<SecurityException>(name) { binder.transactLocally(IBinder.FIRST_CALL_TRANSACTION, data, reply) }
            assertThrows<SecurityException>(name) { binder.transactLocally(IBinder.FIRST_CALL_TRANSACTION + 7, data, reply) }
            assertEquals(2, asked, "$name asks once per call")
        }
    }

    @Test
    fun `binder housekeeping transactions are not gated`() {
        val data = mockk<Parcel>(relaxed = true)
        val reply = mockk<Parcel>(relaxed = true)
        for ((_, create) in implementations()) {
            create { false }.transactLocally(IBinder.INTERFACE_TRANSACTION, data, reply)
        }
    }

    /** onTransact is protected on Binder; every Stub subclass here overrides it as public. */
    private fun IBinder.transactLocally(code: Int, data: Parcel, reply: Parcel) {
        val m = javaClass.getMethod("onTransact", Int::class.java, Parcel::class.java, Parcel::class.java, Int::class.java)
        try {
            m.invoke(this, code, data, reply, 0)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    private fun implementations(): List<Pair<String, (BooleanSupplier) -> IBinder>> {
        val on = BooleanSupplier { true }
        return listOf(
            "VirtualMachineManager" to { a -> VirtualMachineManagerImpl(a) },
            "StorageProxy" to { a -> StorageProxyImpl(a, on, on) },
            "AICorePlus" to { a -> AICorePlusImpl(mockk(relaxed = true), service, a) { true } },
            "WindowManagerPlus" to { a -> WindowManagerPlusImpl(a) },
            "ContinuityBridge" to { a -> ContinuityBridgeImpl(a) },
            "OverlayManagerPlus" to { a -> OverlayManagerPlusImpl(a) },
            "NetworkGovernorPlus" to { a -> NetworkGovernorPlusImpl(a) },
            "ActivityManagerPlus" to { a -> ActivityManagerPlusImpl(a) },
            "TaskManagerPlus" to { a -> TaskManagerPlusImpl(a) },
            "StatusBarGovernorPlus" to { a -> StatusBarGovernorPlusImpl(a) },
            "PackageGovernorPlus" to { a -> PackageGovernorPlusImpl(a) },
            "DisplayTunerPlus" to { a -> DisplayTunerPlusImpl(a) },
            "ApkPatcher" to { a -> ApkPatcherImpl(a, on) },
            "AppInspector" to { a -> AppInspectorImpl(a) },
            "PrivilegedDataSource" to { a -> PrivilegedDataSourceImpl(a) },
            "BackupRestorePlus" to { a -> BackupRestorePlusImpl(a) },
            "DeviceControlPlus" to { a -> DeviceControlPlusImpl(a) },
        )
    }

    private fun allowed(rule: ShizukuService.SubBinderRule, uid: Int) = service.isSubBinderAllowed(rule, uid, 1234)

    private fun enableFeatureOf(rule: ShizukuService.SubBinderRule) {
        rule.feature?.let { setFeature(it, true) }
        rule.consent?.let { setFeature(it, true) }
    }

    private fun setFeature(key: String, on: Boolean) {
        val field = ShizukuService::class.java.getDeclaredField("featureEnabledMap")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(service) as MutableMap<String, Boolean>)[key] = on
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
    }

    @Test
    fun `handoff also needs the personal data option, and the manager is exempt from that alone`() {
        val rule = ShizukuService.RULE_CONTINUITY_BRIDGE
        setFeature(rule.feature, true)
        setFeature(rule.consent, false)
        assertFalse(allowed(rule, APP_UID))
        assertTrue(allowed(rule, MANAGER_UID))
        setFeature(rule.consent, true)
        assertTrue(allowed(rule, APP_UID))
        setFeature(rule.feature, false)
        assertFalse(allowed(rule, MANAGER_UID))
    }
}
