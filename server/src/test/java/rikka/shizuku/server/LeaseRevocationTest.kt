package rikka.shizuku.server

import android.os.Binder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.hidden.compat.PackageManagerApis

/** Suspension leases end when the app that took them loses its Shizuku access. */
class LeaseRevocationTest {
    private lateinit var service: ShizukuService
    private val leases = mockk<SuspensionLeases>(relaxed = true)

    @BeforeEach
    fun setup() {
        mockkStatic(Binder::class)
        every { Binder.getCallingUid() } returns MANAGER_UID
        mockkStatic(PackageManagerApis::class)
        every { PackageManagerApis.getPackagesForUidNoThrow(any()) } returns emptyList()

        val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as sun.misc.Unsafe
        // The constructor starts the real server; updateFlagsForUid needs only these fields.
        service = unsafe.allocateInstance(ShizukuService::class.java) as ShizukuService
        val configManager = mockk<ShizukuConfigManager>(relaxed = true)
        setField(ShizukuService::class.java, "configManager", configManager)
        setField(ShizukuService::class.java, "clientManager", ShizukuClientManager(configManager))
        setField(Service::class.java, "clientManager", ShizukuClientManager(configManager))
        setField(ShizukuService::class.java, "managerAppId", MANAGER_UID)
        setField(ShizukuService::class.java, "secondaryManagerAppId", -1)
        setField(ShizukuService::class.java, "suspensionLeases", leases)
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `denying an app ends its leases`() {
        service.updateFlagsForUid(APP_UID, ConfigManager.MASK_PERMISSION, ConfigManager.FLAG_DENIED)
        verify(exactly = 1) { leases.releaseAll(APP_UID) }
    }

    @Test
    fun `resetting an app's access ends its leases`() {
        service.updateFlagsForUid(APP_UID, ConfigManager.MASK_PERMISSION, 0)
        verify(exactly = 1) { leases.releaseAll(APP_UID) }
    }

    @Test
    fun `allowing an app leaves its leases alone`() {
        service.updateFlagsForUid(APP_UID, ConfigManager.MASK_PERMISSION, ConfigManager.FLAG_ALLOWED)
        verify(exactly = 0) { leases.releaseAll(any()) }
    }

    private fun setField(owner: Class<*>, name: String, value: Any) {
        val field = owner.getDeclaredField(name)
        field.isAccessible = true
        field.set(service, value)
    }

    private companion object {
        const val APP_UID = 10_123
        const val MANAGER_UID = 10_050
    }
}
