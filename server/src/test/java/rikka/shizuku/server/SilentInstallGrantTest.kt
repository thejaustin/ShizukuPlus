package rikka.shizuku.server

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.Log
import af.shizuku.common.compat.Android17Compat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import rikka.shizuku.server.util.PermissionSnapshot
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A silent install must not hand the installed app every runtime permission it asks for
 * (`pm install -g`, `install-create -g`, SessionParams.setGrantAllRequested). A fresh install
 * gets none; where the patcher takes an existing app off and puts it back, the app gets back
 * exactly what it held before.
 */
class SilentInstallGrantTest {

    /** Every command the code under test ran, and every grant it made, in order. */
    private val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val commands get() = events.filter { !it.startsWith("grant ") }
    private val grants get() = events.filter { it.startsWith("grant ") }.map { it.removePrefix("grant ") }

    @BeforeEach
    fun setup() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { Log.d(any(), any<String>()) } returns 0

        val runtime = mockk<Runtime>(relaxed = true)
        every { runtime.exec(any<Array<String>>()) } answers {
            val args = firstArg<Array<String>>()
            events += args.joinToString(" ")
            val out = if ("install-create" in args) "Success: created install session [7]\n" else "Success\n"
            mockk<Process>(relaxed = true).also { p ->
                every { p.inputStream } returns ByteArrayInputStream(out.toByteArray())
                every { p.waitFor() } returns 0
            }
        }
        mockkStatic(Runtime::class)
        every { Runtime.getRuntime() } returns runtime

        mockkStatic(Android17Compat::class)
        every { Android17Compat.getApplicationInfo(PKG, any(), any()) } returns ApplicationInfo().apply { uid = 10_200 }
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } returns PackageInfo().apply {
            requestedPermissions = arrayOf(CAMERA, INTERNET, LOCATION, CONTACTS)
            requestedPermissionsFlags = intArrayOf(3, 3, 1, 3)
        }
        every { Android17Compat.grantRuntimePermission(any(), any(), any()) } answers {
            events += "grant ${secondArg<String>()}"
            // The system refuses to "grant" an install-time permission.
            if (secondArg<String>() == INTERNET) throw SecurityException("not a changeable permission type")
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `granted permissions are read from the flags, not from the request list`() {
        assertEquals(listOf("a", "c"), PermissionSnapshot.grantedOf(arrayOf("a", "b", "c"), intArrayOf(2, 1, 3)))
        assertEquals(emptyList(), PermissionSnapshot.grantedOf(arrayOf("a"), intArrayOf(0)))
        assertEquals(emptyList(), PermissionSnapshot.grantedOf(null, intArrayOf(2)))
        assertEquals(emptyList(), PermissionSnapshot.grantedOf(arrayOf("a"), null))
        // A short flags array never grants what it does not mention.
        assertEquals(listOf("a"), PermissionSnapshot.grantedOf(arrayOf("a", "b"), intArrayOf(2)))
    }

    @Test
    fun `a package that is not installed has nothing to carry over`() {
        every { Android17Compat.getPackageInfo("com.example.absent", any(), any()) } returns null
        assertEquals(emptyList(), PermissionSnapshot.capture("com.example.absent", 0))
    }

    @Test
    fun `regrant counts what the system accepted and survives a refusal`() {
        assertEquals(2, PermissionSnapshot.regrant(PKG, 0, listOf(CAMERA, INTERNET, CONTACTS)))
        assertEquals(listOf(CAMERA, INTERNET, CONTACTS), grants)
    }

    @Test
    fun `PackageGovernor installApk does not grant every permission`() {
        assertTrue(PackageGovernorPlusImpl { true }.installApk("/storage/emulated/0/Download/app.apk"))
        assertEquals(listOf("pm install /storage/emulated/0/Download/app.apk"), commands)
        assertEquals(emptyList(), grants)
    }

    @Test
    fun `BackupRestore createInstallSession does not grant every permission`() {
        assertEquals(7, BackupRestorePlusImpl { true }.createInstallSession(PKG))
        assertEquals(listOf("pm install-create"), commands)
        assertEquals(emptyList(), grants)
    }

    @Test
    fun `restoring the original APK gives back exactly what was granted before`() {
        val patcher = ApkPatcherImpl({ true }, { true })
        sessionsOf(patcher)[PKG] = listOf("/nonexistent/${PKG}_orig_base.apk")

        assertTrue(patcher.restoreOriginal(PKG))

        assertFalse(events.any { it.split(" ").contains("-g") }, "no install may use -g: $events")
        // Everything that was granted, attempted once each; LOCATION was never granted.
        assertEquals(listOf(CAMERA, INTERNET, CONTACTS), grants)
        val commit = events.indexOfFirst { it.startsWith("pm install-commit") }
        val uninstall = events.indexOfFirst { it.startsWith("pm uninstall") }
        assertTrue(uninstall in 0 until commit, "uninstall then install: $events")
        assertTrue(events.indexOf("grant $CAMERA") > commit, "grants come after the install: $events")
    }

    @Test
    fun `an app that held nothing is granted nothing on restore`() {
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } returns PackageInfo().apply {
            requestedPermissions = arrayOf(CAMERA, LOCATION)
            requestedPermissionsFlags = intArrayOf(1, 1)
        }
        val patcher = ApkPatcherImpl({ true }, { true })
        sessionsOf(patcher)[PKG] = listOf("/nonexistent/${PKG}_orig_base.apk")

        assertTrue(patcher.restoreOriginal(PKG))

        assertFalse(events.any { it.split(" ").contains("-g") }, "no install may use -g: $events")
        assertEquals(emptyList(), grants)
    }

    @Test
    fun `an app a failed patch left uninstalled gets back what it held when the session began`() {
        every { Android17Compat.getApplicationInfo(PKG, any(), any()) } returns null
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } returns null
        val patcher = ApkPatcherImpl({ true }, { true })
        sessionsOf(patcher)[PKG] = listOf("/nonexistent/${PKG}_orig_base.apk")
        val field = ApkPatcherImpl::class.java.getDeclaredField("grantedBefore")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(patcher) as ConcurrentHashMap<String, List<String>>)[PKG] = listOf(CAMERA)

        assertTrue(patcher.restoreOriginal(PKG))

        assertFalse(commands.any { it.startsWith("pm uninstall") }, "nothing to uninstall: $events")
        assertEquals(listOf(CAMERA), grants)
    }

    @Test
    fun `nothing is granted when the install fails`() {
        val runtime = Runtime.getRuntime()
        every { runtime.exec(match<Array<String>> { "install-commit" in it }) } answers {
            events += firstArg<Array<String>>().joinToString(" ")
            mockk<Process>(relaxed = true).also { p -> every { p.waitFor() } returns 1 }
        }
        val patcher = ApkPatcherImpl({ true }, { true })
        sessionsOf(patcher)[PKG] = listOf("/nonexistent/${PKG}_orig_base.apk")

        assertFalse(patcher.restoreOriginal(PKG))
        assertEquals(emptyList(), grants)
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionsOf(patcher: ApkPatcherImpl): ConcurrentHashMap<String, List<String>> {
        val field = ApkPatcherImpl::class.java.getDeclaredField("sessions")
        field.isAccessible = true
        return field.get(patcher) as ConcurrentHashMap<String, List<String>>
    }

    private companion object {
        const val PKG = "com.example.patched"
        const val CAMERA = "android.permission.CAMERA"
        const val INTERNET = "android.permission.INTERNET"
        const val LOCATION = "android.permission.ACCESS_FINE_LOCATION"
        const val CONTACTS = "android.permission.READ_CONTACTS"
    }
}
