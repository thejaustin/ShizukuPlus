package rikka.shizuku.server

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Binder
import android.util.Log
import af.shizuku.common.compat.Android17Compat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import rikka.shizuku.server.util.PermissionSnapshot
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        // Mid-session the app is still the debug-patched build. Without the flag the constructor's
        // background sweep may see a restored install and delete the originals before a test
        // registers its session, which only shows up on slower or faster runners.
        every { Android17Compat.getApplicationInfo(PKG, any(), any()) } returns ApplicationInfo().apply {
            uid = 10_200
            flags = ApplicationInfo.FLAG_DEBUGGABLE
        }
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
    fun `capture returns null when PackageInfo is missing, throws, or has incomplete flags`() {
        every { Android17Compat.getPackageInfo("com.example.absent", any(), any()) } returns null
        assertNull(PermissionSnapshot.capture("com.example.absent", 0))

        every { Android17Compat.getPackageInfo("com.example.throws", any(), any()) } throws RuntimeException("binder dead")
        assertNull(PermissionSnapshot.capture("com.example.throws", 0))

        every { Android17Compat.getPackageInfo("com.example.noflags", any(), any()) } returns PackageInfo().apply {
            requestedPermissions = arrayOf(CAMERA)
            requestedPermissionsFlags = null
        }
        assertNull(PermissionSnapshot.capture("com.example.noflags", 0))

        every { Android17Compat.getPackageInfo("com.example.empty", any(), any()) } returns PackageInfo().apply {
            requestedPermissions = null
            requestedPermissionsFlags = null
        }
        assertEquals(emptyList(), PermissionSnapshot.capture("com.example.empty", 0))
    }

    @Test
    fun `regrant counts what the system accepted and skips already-granted install-time permissions`() {
        val result = PermissionSnapshot.regrant(PKG, 0, listOf(CAMERA, INTERNET, CONTACTS))
        assertTrue(result.ok)
        assertEquals(2, result.granted)
        assertEquals(emptyList(), result.failed)
        assertEquals(listOf(CAMERA, INTERNET, CONTACTS), grants)
        // INTERNET is already granted in PackageInfo, so no pm grant fallback is spawned for it.
        assertFalse(commands.any { it.startsWith("pm grant") }, "unexpected pm grant: $commands")
    }

    @Test
    fun `PackageGovernor installApk does not grant every permission`() {
        assertTrue(PackageGovernorPlusImpl { true }.installApk("/storage/emulated/0/Download/app.apk"))
        assertEquals(listOf("pm install --user 0 /storage/emulated/0/Download/app.apk"), commands)
        assertEquals(emptyList(), grants)
    }

    @Test
    fun `BackupRestore createInstallSession does not grant every permission`() {
        assertEquals(7, BackupRestorePlusImpl { true }.createInstallSession(PKG))
        assertEquals(listOf("pm install-create --user 0"), commands)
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

    @Test
    fun `failed capture refuses restoreOriginal instead of wiping runtime permissions`(@TempDir tempDir: File) {
        val origApk = File(tempDir, "${PKG}_orig_base.apk").apply { writeText("apk") }
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } throws RuntimeException("binder error")
        // Still the debug-patched build, so the constructor's background sweep keeps the original.
        every { Android17Compat.getApplicationInfo(PKG, any(), any()) } returns ApplicationInfo().apply {
            uid = 10_200
            flags = ApplicationInfo.FLAG_DEBUGGABLE
        }
        val patcher = ApkPatcherImpl({ true }, { true }, tempDir)
        sessionsOf(patcher)[PKG] = listOf(origApk.absolutePath)

        assertFalse(patcher.restoreOriginal(PKG))
        assertTrue(commands.isEmpty(), "must not uninstall or reinstall on failed capture: $commands")
        assertTrue(origApk.exists(), "originals must be kept when capture fails")
    }

    @Test
    fun `failed restoreOriginal persists live grants for retry and across server restart`(@TempDir tempDir: File) {
        val origApk = File(tempDir, "${PKG}_orig_base.apk").apply { writeText("apk") }
        val runtime = Runtime.getRuntime()
        var failCommit = true
        every { runtime.exec(match<Array<String>> { "install-commit" in it }) } answers {
            events += firstArg<Array<String>>().joinToString(" ")
            val code = if (failCommit) 1 else 0
            mockk<Process>(relaxed = true).also { p -> every { p.waitFor() } returns code }
        }
        val first = ApkPatcherImpl({ true }, { true }, tempDir)
        sessionsOf(first)[PKG] = listOf(origApk.absolutePath)

        // First restore captures live grants, uninstalls, then fails on install-commit.
        assertFalse(first.restoreOriginal(PKG))
        assertTrue(origApk.exists(), "originals kept on failed reinstall")
        assertTrue(File(tempDir, "${PKG}_perms.txt").isFile, "live grants persisted on disk before uninstall")

        // App is now uninstalled and a fresh server instance starts (empty in-memory maps).
        failCommit = false
        every { Android17Compat.getApplicationInfo(PKG, any(), any()) } returns null
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } returns null
        val second = ApkPatcherImpl({ true }, { true }, tempDir)

        assertTrue(second.restoreOriginal(PKG))
        assertEquals(listOf(CAMERA, INTERNET, CONTACTS), grants)
        assertFalse(origApk.exists(), "originals cleaned up after successful restore")
        assertFalse(File(tempDir, "${PKG}_perms.txt").exists(), "saved grants file cleaned up after restore")
    }

    @Test
    fun `restoreOriginal targets the calling user for uninstall, install session, capture and grants`(@TempDir tempDir: File) {
        val workUser = 10
        mockkStatic(Binder::class)
        every { Binder.getCallingUid() } returns workUser * 100_000 + 10_200
        val capturedUsers = mutableListOf<Int>()
        val grantedUsers = mutableListOf<Int>()
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } answers {
            capturedUsers += thirdArg<Int>()
            PackageInfo().apply {
                requestedPermissions = arrayOf(CAMERA, INTERNET)
                requestedPermissionsFlags = intArrayOf(3, 3)
            }
        }
        every { Android17Compat.grantRuntimePermission(any(), any(), any()) } answers {
            grantedUsers += thirdArg<Int>()
            events += "grant ${secondArg<String>()}"
            if (secondArg<String>() == INTERNET) throw SecurityException("not changeable")
        }

        val origApk = File(tempDir, "${PKG}_orig_base.apk").apply { writeText("apk") }
        val patcher = ApkPatcherImpl({ true }, { true }, tempDir)
        sessionsOf(patcher)[PKG] = listOf(origApk.absolutePath)

        assertTrue(patcher.restoreOriginal(PKG))
        assertTrue(commands.any { it == "pm uninstall --user 10 -k $PKG" }, "uninstall must target user 10: $commands")
        assertTrue(commands.any { it == "pm install-create --user 10" }, "install-create must target user 10: $commands")
        assertTrue(capturedUsers.all { it == workUser } && capturedUsers.isNotEmpty(), "capture users: $capturedUsers")
        assertTrue(grantedUsers.all { it == workUser } && grantedUsers.isNotEmpty(), "grant users: $grantedUsers")
    }

    @Test
    fun `regrant falls back to pm grant when binder grant fails on an ungranted runtime permission`() {
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } returns PackageInfo().apply {
            requestedPermissions = arrayOf(CAMERA, INTERNET)
            requestedPermissionsFlags = intArrayOf(1, 3) // CAMERA not granted yet, INTERNET granted
        }
        every { Android17Compat.grantRuntimePermission(PKG, CAMERA, 0) } throws RuntimeException("binder failed")

        val result = PermissionSnapshot.regrant(PKG, 0, listOf(CAMERA, INTERNET))
        assertTrue(result.ok)
        assertEquals(1, result.granted)
        assertTrue(commands.contains("pm grant --user 0 $PKG $CAMERA"), "expected pm grant fallback: $commands")
    }

    @Test
    fun `restoreOriginal returns false and keeps originals when both binder and pm grant fail, then succeeds on retry`(@TempDir tempDir: File) {
        val origApk = File(tempDir, "${PKG}_orig_base.apk").apply { writeText("apk") }
        var installed = false
        var failCameraGrant = true
        val runtime = Runtime.getRuntime()
        every { runtime.exec(match<Array<String>> { it.size >= 2 && it[0] == "pm" && it[1] == "grant" }) } answers {
            events += firstArg<Array<String>>().joinToString(" ")
            val code = if (failCameraGrant) 1 else 0
            mockk<Process>(relaxed = true).also { p -> every { p.waitFor() } returns code }
        }
        every { runtime.exec(match<Array<String>> { "install-commit" in it }) } answers {
            events += firstArg<Array<String>>().joinToString(" ")
            installed = true
            mockk<Process>(relaxed = true).also { p -> every { p.waitFor() } returns 0 }
        }
        every { Android17Compat.getPackageInfo(PKG, any(), any()) } answers {
            PackageInfo().apply {
                requestedPermissions = arrayOf(CAMERA, INTERNET)
                // Before reinstall CAMERA was granted; after reinstall it starts ungranted.
                requestedPermissionsFlags = if (!installed) intArrayOf(3, 3) else intArrayOf(1, 3)
            }
        }
        every { Android17Compat.grantRuntimePermission(PKG, any(), any()) } answers {
            events += "grant ${secondArg<String>()}"
            when {
                secondArg<String>() == INTERNET -> throw SecurityException("not changeable")
                secondArg<String>() == CAMERA && failCameraGrant -> throw RuntimeException("binder failed")
            }
        }

        val patcher = ApkPatcherImpl({ true }, { true }, tempDir)
        sessionsOf(patcher)[PKG] = listOf(origApk.absolutePath)

        // First call installs APK, fails both binder and pm grant for CAMERA -> returns false and keeps originals.
        assertFalse(patcher.restoreOriginal(PKG))
        assertTrue(origApk.exists(), "originals must remain when regrant fails")
        assertTrue(File(tempDir, "${PKG}_perms.txt").isFile, "saved grants must remain when regrant fails")

        // Retry succeeds without uninstalling/reinstalling again and cleans up.
        val installsBeforeRetry = commands.count { it.startsWith("pm install-commit") }
        failCameraGrant = false
        assertTrue(patcher.restoreOriginal(PKG))
        assertEquals(installsBeforeRetry, commands.count { it.startsWith("pm install-commit") }, "retry should only regrant")
        assertFalse(origApk.exists(), "originals deleted once regrant succeeds")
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
