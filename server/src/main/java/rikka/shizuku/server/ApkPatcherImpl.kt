package rikka.shizuku.server

import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IApkPatcher
import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.UserHandleCompat
import rikka.shizuku.server.util.InputValidationUtils
import rikka.shizuku.server.util.PermissionSnapshot
import rikka.shizuku.server.util.ShellExecutor
import rikka.shizuku.server.util.VettedArchive
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]).
 * @param unrestricted the "Unrestricted app data access" developer option. Making an app
 *     debuggable lets the shell read and replace its private data, so starting a temp-debug
 *     session or moving data through one needs it on. Restoring the original APK never does,
 *     so turning the option off can't strand a patched app.
 */
class ApkPatcherImpl private constructor(
    private val tmpDir: File,
    private val allowed: java.util.function.BooleanSupplier,
    private val unrestricted: java.util.function.BooleanSupplier,
) : IApkPatcher.Stub() {
    constructor(
        allowed: java.util.function.BooleanSupplier,
        unrestricted: java.util.function.BooleanSupplier,
    ) : this(File(TMP_DIR), allowed, unrestricted)

    internal constructor(
        allowed: java.util.function.BooleanSupplier,
        unrestricted: java.util.function.BooleanSupplier,
        tmpDir: File,
    ) : this(tmpDir, allowed, unrestricted)

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "ApkPatcher")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TMP_DIR = "/data/local/tmp/splus_td"
        private const val TAG = "ApkPatcher"
        private val PERMISSION_NAME_REGEX = Regex("^[A-Za-z0-9._]+$")
    }

    // pkg → list of saved original APK paths (base first, then splits)
    private val sessions = ConcurrentHashMap<String, List<String>>()

    // pkg → permissions it held before uninstall; backed on disk in tmpDir so a failed reinstall
    // retry or a server restart can still restore the app's original runtime permissions.
    private val grantedBefore = ConcurrentHashMap<String, List<String>>()

    // Packages whose original APK reinstall succeeded in restoreOriginal() but whose re-grant
    // failed: a retry re-grants from the saved snapshot rather than re-capturing stripped grants.
    private val pendingRegrantOnly: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // Packages inside prepareTempDebug(): their originals are on disk but not yet in [sessions].
    private val preparing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // Held for a whole sweep and while marking a package as preparing, so a sweep that already
    // listed TMP_DIR can't delete an original that prepareTempDebug() is writing.
    private val sweepLock = Any()

    init {
        // Sessions live only in memory, so a server restart used to strand the saved originals in
        // TMP_DIR: restoreOriginal() then refused (no session) and nothing ever deleted them.
        // Sweep originals whose app is no longer the debug-patched build; keep the rest so
        // sessionPaths() can pick the session back up.
        Thread({ runCatching { sweepStaleTempFiles() } }, "ApkPatcherSweep").start()
    }

    /**
     * True only when [packageName] is installed and is not the debug build, i.e. the original is
     * back. A missing package keeps its originals: a failed patch install leaves the app
     * uninstalled, and the saved copy is then the only way to reinstall it.
     */
    private fun isRestoredInstall(packageName: String): Boolean =
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, 0)
            ai != null && (ai.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0
        } catch (e: Exception) {
            false
        }

    private fun grantsFile(packageName: String): File = File(tmpDir, "${packageName}_perms.txt")

    private fun saveGrants(packageName: String, grants: List<String>) {
        grantedBefore[packageName] = grants
        runCatching {
            tmpDir.mkdirs()
            grantsFile(packageName).writeText(grants.joinToString("\n"))
        }.onFailure { e ->
            Log.w(TAG, "could not persist permission snapshot for $packageName", e)
        }
    }

    private fun loadSavedGrants(packageName: String): List<String>? {
        grantedBefore[packageName]?.let { return it }
        val file = grantsFile(packageName)
        if (!file.isFile) return null
        return runCatching {
            val perms = file.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && PERMISSION_NAME_REGEX.matches(it) }
            grantedBefore[packageName] = perms
            perms
        }.onFailure { e ->
            Log.w(TAG, "could not read persisted permission snapshot for $packageName", e)
        }.getOrNull()
    }

    private fun clearSavedGrants(packageName: String) {
        grantedBefore.remove(packageName)
        runCatching { grantsFile(packageName).delete() }
    }

    private fun savedOriginals(packageName: String): List<String> =
        tmpDir
            .listFiles()
            ?.filter { it.name.startsWith("${packageName}_orig_") }
            // base first, then splits, matching what prepareTempDebug records
            ?.sortedBy { if (it.name.endsWith("_orig_base.apk")) 0 else 1 }
            ?.map { it.absolutePath }
            .orEmpty()

    /**
     * The saved originals for an active session. After a server restart the in-memory map is
     * empty, so recover the session from TMP_DIR unless the original build is already back:
     * that covers an app still on the patched build, and one left uninstalled by a restart
     * between uninstalling and installing the patched copy.
     */
    private fun sessionPaths(packageName: String): List<String>? {
        sessions[packageName]?.let { return it }
        val saved = savedOriginals(packageName)
        if (saved.isEmpty() || isRestoredInstall(packageName)) return null
        sessions[packageName] = saved
        return saved
    }

    private fun sweepStaleTempFiles() = synchronized(sweepLock) {
        val tracked = sessions.values.flatten().toSet()
        tmpDir.listFiles()?.forEach { f ->
            if (f.absolutePath in tracked) return@forEach
            if (preparing.any { f.name.startsWith("${it}_") }) return@forEach
            when {
                // A leftover patched copy is never needed again.
                f.name.contains("_dbg_") -> f.delete()
                f.name.contains("_orig_") -> {
                    val pkg = f.name.substringBefore("_orig_")
                    if (isRestoredInstall(pkg)) f.delete()
                }
                f.name.endsWith("_perms.txt") -> {
                    val pkg = f.name.substringBefore("_perms.txt")
                    if (!sessions.containsKey(pkg) && !grantedBefore.containsKey(pkg) && isRestoredInstall(pkg)) f.delete()
                }
            }
        }
    }

    private fun pipe(vararg args: String): ParcelFileDescriptor? = try {
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        Thread {
            try {
                // Nobody reads stderr; an undrained pipe past ~64KB would hang the child and the reader.
                val proc = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.to(java.io.File("/dev/null"))).start()
                try {
                    proc.inputStream.use { src ->
                        ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { dst ->
                            src.copyTo(dst)
                        }
                    }
                    proc.waitFor()
                } finally {
                    proc.destroy()
                }
            } catch (_: Exception) {
                try { writeSide.close() } catch (_: Exception) {}
            }
        }.also { it.isDaemon = true }.start()
        readSide
    } catch (_: Exception) { null }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    private fun packageManagerService(): Any? = try {
        val binder = ServiceManager.getService("package") ?: return null
        Class.forName("android.content.pm.IPackageManager\$Stub")
            .getDeclaredMethod("asInterface", IBinder::class.java).invoke(null, binder)
    } catch (_: Exception) { null }

    // IPackageManager.deletePackageAsUser with DELETE_KEEP_DATA=1 flag.
    // Primary path for uninstalling during APK patching without wiping app data.
    private fun uninstallKeepData(packageName: String, userId: Int): Boolean {
        if (BootCriticalPackages.refuse(TAG, "uninstallKeepData", packageName, userId)) return false
        try {
            val pm = packageManagerService() ?: error("no package service")
            val latch = CountDownLatch(1)
            var result = -1
            // Parcel.writeStrongBinder() requires a real android.os.Binder — Proxy.newProxyInstance
            // implementing IBinder can't be marshaled cross-process and causes the call to throw.
            // IPackageDeleteObserver: packageDeleted(String packageName, int returnCode) at FIRST_CALL_TRANSACTION.
            val observer = object : android.os.Binder() {
                init { attachInterface(null, "android.content.pm.IPackageDeleteObserver") }
                override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                    return when (code) {
                        IBinder.FIRST_CALL_TRANSACTION -> {
                            data.enforceInterface("android.content.pm.IPackageDeleteObserver")
                            data.readString() // packageName (unused)
                            result = data.readInt()
                            latch.countDown()
                            reply?.writeNoException()
                            true
                        }
                        else -> super.onTransact(code, data, reply, flags)
                    }
                }
            }
            val invoked = pm.javaClass.methods
                .filter { it.name == "deletePackageAsUser" }
                .any { m ->
                    runCatching {
                        val DELETE_KEEP_DATA = 1
                        when (m.parameterTypes.size) {
                            4 -> m.invoke(pm, packageName, observer, userId, DELETE_KEEP_DATA)
                            5 -> m.invoke(pm, packageName, null, observer, userId, DELETE_KEEP_DATA)
                            else -> return@any false
                        }
                        true
                    }.getOrDefault(false)
                }
            if (invoked) {
                latch.await(30, TimeUnit.SECONDS)
                return result == 1 // DELETE_SUCCEEDED
            }
        } catch (e: Exception) {
            Log.w(TAG, "uninstallKeepData IPC failed for $packageName, falling back to exec", e)
        }
        return ShellExecutor.execCode("pm", "uninstall", "--user", userId.toString(), "-k", packageName) == 0
    }

    private fun findAllApks(packageName: String): List<String> {
        // Primary: ApplicationInfo.sourceDir + splitSourceDirs — direct Binder IPC, no exec
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            if (ai != null) {
                val paths = mutableListOf<String>()
                ai.sourceDir?.let { if (it.isNotEmpty()) paths.add(it) }
                ai.splitSourceDirs?.forEach { if (it.isNotEmpty()) paths.add(it) }
                if (paths.isNotEmpty()) return paths
            }
        } catch (e: Exception) {
            Log.w(TAG, "findAllApks IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm path exec
        val out = ShellExecutor.exec("pm", "path", packageName)
        return out.lines()
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
    }

    /**
     * Puts [packageName] back after uninstallKeepData() and gives it the permissions in [granted]
     * (a [PermissionSnapshot] taken before the uninstall). The install itself grants nothing:
     * it used to grant every runtime permission the app requests (`-g`, setGrantAllRequested),
     * which handed the app camera, location, contacts and the rest without the user ever
     * being asked. Re-granting the earlier set keeps the app working as it did.
     */
    private fun reinstall(packageName: String, apkPaths: List<String>, granted: List<String>, userId: Int): Boolean {
        if (!installViaSession(apkPaths, userId)) return false
        val result = PermissionSnapshot.regrant(packageName, userId, granted)
        Log.i(TAG, "reinstalled $packageName for user $userId, re-granted ${result.granted} of ${granted.size} permissions it held")
        if (!result.ok) {
            Log.w(TAG, "failed to re-grant permissions for $packageName (user $userId): ${result.failed}")
            return false
        }
        return true
    }

    /**
     * Install a list of APK files atomically via a pm install session.
     * Works for both single APKs and split APK sets.
     * All APKs must be signed with the same certificate.
     *
     * Primary: IPackageInstaller Binder IPC (Samsung SELinux compatible, no exec).
     * Fallback: pm install-create/write/commit exec (blocked on Samsung OneUI 8).
     */
    private fun installViaSession(apkPaths: List<String>, userId: Int): Boolean {
        if (apkPaths.isEmpty()) return false
        // Primary: IPackageInstaller Binder IPC
        if (installViaSessionIpc(apkPaths, userId)) return true
        Log.w(TAG, "IPC install failed, falling back to exec pm install-create/write/commit")
        // Fallback: exec-based (blocked on Samsung OneUI 8). No -g: see reinstall().
        val sessionOut = ShellExecutor.exec("pm", "install-create", "--user", userId.toString())
        val sessionId = Regex("\\[(\\d+)]").find(sessionOut)?.groupValues?.get(1)?.toIntOrNull()
            ?: return false

        for (path in apkPaths) {
            val fileName = File(path).name
            val splitName = when {
                fileName.contains("_orig_") -> fileName.substringAfter("_orig_")
                fileName.contains("_dbg_")  -> fileName.substringAfter("_dbg_")
                else                        -> fileName
            }
            if (ShellExecutor.execCode("pm", "install-write", sessionId.toString(), splitName, path) != 0) {
                ShellExecutor.execCode("pm", "install-abandon", sessionId.toString())
                return false
            }
        }
        return ShellExecutor.execCode("pm", "install-commit", sessionId.toString()) == 0
    }

    // IPC-based install via IPackageInstaller. Uses a raw Binder to implement
    // the IIntentSender callback without needing a Context or PendingIntent.
    private fun installViaSessionIpc(apkPaths: List<String>, userId: Int): Boolean {
        return try {
            val pm = packageManagerService() ?: return false
            val installer = pm.javaClass.methods.firstOrNull { it.name == "getPackageInstaller" }
                ?.invoke(pm) ?: return false

            // SessionParams: MODE_FULL_INSTALL = 1
            val paramsClass = Class.forName("android.content.pm.PackageInstaller\$SessionParams")
            val params = paramsClass.getConstructor(Int::class.java).newInstance(1)

            // createSession(params, callerPackageName, [attributionTag,] userId)
            val sessionId = installer.javaClass.methods.filter { it.name == "createSession" }
                .firstNotNullOfOrNull { m ->
                    runCatching {
                        when (m.parameterTypes.size) {
                            4 -> m.invoke(installer, params, "com.android.shell", null, userId) as? Int
                            3 -> m.invoke(installer, params, "com.android.shell", userId) as? Int
                            2 -> m.invoke(installer, params, "com.android.shell") as? Int
                            else -> null
                        }?.takeIf { it >= 0 }
                    }.getOrNull()
                } ?: return false

            // openSession(sessionId) → IPackageInstallerSession
            val session = installer.javaClass.methods.firstOrNull { it.name == "openSession" }
                ?.invoke(installer, sessionId) ?: run {
                installer.javaClass.methods.firstOrNull { it.name == "abandonSession" }?.invoke(installer, sessionId)
                return false
            }

            // Write each APK via openWrite(name, offsetBytes, lengthBytes)
            for (apkPath in apkPaths) {
                val file = File(apkPath)
                val splitName = when {
                    file.name.contains("_orig_") -> file.name.substringAfter("_orig_")
                    file.name.contains("_dbg_")  -> file.name.substringAfter("_dbg_")
                    else                         -> file.name
                }
                val pfd = session.javaClass.methods.filter { it.name == "openWrite" }
                    .firstNotNullOfOrNull { m ->
                        runCatching {
                            when (m.parameterTypes.size) {
                                3 -> m.invoke(session, splitName, 0L, file.length()) as? ParcelFileDescriptor
                                else -> null
                            }
                        }.getOrNull()
                    }
                if (pfd == null) {
                    session.javaClass.methods.firstOrNull { it.name == "abandon" }?.invoke(session)
                    return false
                }
                try {
                    file.inputStream().use { src ->
                        ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { dst -> src.copyTo(dst) }
                    }
                    session.javaClass.methods.firstOrNull { it.name == "fsync" }?.invoke(session, pfd)
                } catch (_: Exception) {
                    session.javaClass.methods.firstOrNull { it.name == "abandon" }?.invoke(session)
                    return false
                }
            }

            // Commit with a local IntentSender backed by a raw Binder
            val latch = CountDownLatch(1)
            var success = false
            val intentSender = createLocalIntentSender { intent ->
                val status = intent?.getIntExtra("android.content.pm.extra.STATUS", -1) ?: -1
                success = (status == 0) // PackageInstaller.STATUS_SUCCESS
                latch.countDown()
            } ?: run {
                session.javaClass.methods.firstOrNull { it.name == "abandon" }?.invoke(session)
                return false
            }

            val commitMethods = session.javaClass.methods.filter { it.name == "commit" }
            val committed = commitMethods.any { m ->
                runCatching {
                    when (m.parameterTypes.size) {
                        2 -> m.invoke(session, intentSender, false).let { true }
                        1 -> m.invoke(session, intentSender).let { true }
                        else -> false
                    }
                }.getOrDefault(false)
            }
            if (!committed) {
                session.javaClass.methods.firstOrNull { it.name == "abandon" }?.invoke(session)
                return false
            }

            latch.await(60, TimeUnit.SECONDS)
            if (!success) session.javaClass.methods.firstOrNull { it.name == "abandon" }?.invoke(session)
            success
        } catch (e: Exception) {
            Log.w(TAG, "installViaSessionIpc failed", e)
            false
        }
    }

    // Create an IntentSender that delivers the result Intent to [callback] without
    // needing a Context. Uses a raw Binder as the IIntentSender implementation:
    // IIntentSender.Stub.asInterface(binder) creates a proxy that calls binder.transact(),
    // which invokes our onTransact() where we read the Intent from the Parcel.
    private fun createLocalIntentSender(callback: (android.content.Intent?) -> Unit): android.content.IntentSender? {
        return try {
            val iIntentSenderDescriptor = "android.content.IIntentSender"
            val rawBinder = object : android.os.Binder() {
                init { attachInterface(null, iIntentSenderDescriptor) }
                override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                    if (code == android.os.IBinder.FIRST_CALL_TRANSACTION) {
                        data.enforceInterface(iIntentSenderDescriptor)
                        data.readInt() // int code
                        val hasIntent = data.readInt() != 0
                        val intent = if (hasIntent) android.content.Intent.CREATOR.createFromParcel(data) else null
                        callback(intent)
                        reply?.writeNoException()
                        return true
                    }
                    return super.onTransact(code, data, reply, flags)
                }
            }
            val iIntentSenderStub = Class.forName("android.content.IIntentSender\$Stub")
            val asInterface = iIntentSenderStub.getMethod("asInterface", android.os.IBinder::class.java)
            val iSender = asInterface.invoke(null, rawBinder)
            val ctor = android.content.IntentSender::class.java
                .getDeclaredConstructor(Class.forName("android.content.IIntentSender"))
            ctor.isAccessible = true
            ctor.newInstance(iSender)
        } catch (e: Exception) {
            Log.w(TAG, "createLocalIntentSender failed", e)
            null
        }
    }

    private fun dataAccessAllowed(): Boolean {
        if (unrestricted.asBoolean) return true
        Log.w(TAG, "temp-debug data access refused: developer option off")
        return false
    }

    override fun prepareTempDebug(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (!dataAccessAllowed()) return false
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        if (sessionPaths(packageName) != null) return true
        if (!synchronized(sweepLock) { preparing.add(packageName) }) return false
        try {
            return prepareTempDebugLocked(packageName)
        } finally {
            preparing.remove(packageName)
        }
    }

    private fun prepareTempDebugLocked(packageName: String): Boolean {
        val apkPaths = findAllApks(packageName)
        if (apkPaths.isEmpty()) return false

        tmpDir.mkdirs()

        // Save all original APKs to temp dir
        val origPaths = mutableListOf<String>()
        for (path in apkPaths) {
            val fileName = File(path).name  // base.apk, split_config.arm64_v8a.apk, etc.
            val dest = File(tmpDir, "${packageName}_orig_$fileName").absolutePath
            try {
                File(path).copyTo(File(dest), overwrite = true)
            } catch (e: Exception) {
                Log.w(TAG, "copyTo failed for $path, falling back to exec cp", e)
                if (ShellExecutor.execCode("cp", path, dest) != 0) {
                    origPaths.forEach { File(it).delete() }
                    return false
                }
            }
            origPaths.add(dest)
        }

        // Patch base APK manifest; sign ALL APKs with the same ephemeral key.
        // Android requires all APKs in a session to share a certificate, so signing
        // must happen before uninstall, and all with the same ApkSigner instance.
        val patchedPaths = mutableListOf<String>()
        try {
            for (origPath in origPaths) {
                val origBytes = File(origPath).readBytes()
                val fileName = File(origPath).name
                val isBase = fileName.endsWith("_orig_base.apk") || !fileName.contains("split_")
                val toSign = if (isBase) ApkBinaryXmlPatcher.patch(origBytes) else origBytes
                val signed = ApkSigner.sign(toSign)
                val patchedPath = File(tmpDir, "${packageName}_dbg_${fileName.substringAfter("_orig_")}").absolutePath
                File(patchedPath).writeBytes(signed)
                patchedPaths.add(patchedPath)
            }
        } catch (e: Exception) {
            Log.w(TAG, "patching or signing failed for $packageName", e)
            origPaths.forEach { File(it).delete() }
            patchedPaths.forEach { File(it).delete() }
            return false
        }

        // Taken before the uninstall, which may drop the grants along with the package.
        // Refuse to uninstall if the current grants cannot be read.
        val userId = callingUserId()
        val granted = PermissionSnapshot.capture(packageName, userId)
        if (granted == null) {
            Log.w(TAG, "refusing prepareTempDebug for $packageName (user $userId): could not capture granted permissions")
            origPaths.forEach { File(it).delete() }
            patchedPaths.forEach { File(it).delete() }
            return false
        }
        saveGrants(packageName, granted)

        // pm uninstall -k preserves all app data
        if (!uninstallKeepData(packageName, userId)) {
            origPaths.forEach { File(it).delete() }
            patchedPaths.forEach { File(it).delete() }
            clearSavedGrants(packageName)
            return false
        }

        val installed = reinstall(packageName, patchedPaths, granted, userId)
        patchedPaths.forEach { File(it).delete() }

        if (!installed) {
            // Attempt recovery by reinstalling the originals; keep originals and saved grants if recovery fails.
            val stillInstalled = runCatching { Android17Compat.getApplicationInfo(packageName, 0L, userId) != null }.getOrDefault(false)
            val recovered = (!stillInstalled || uninstallKeepData(packageName, userId)) && reinstall(packageName, origPaths, granted, userId)
            if (recovered) {
                clearSavedGrants(packageName)
                origPaths.forEach { File(it).delete() }
            }
            return false
        }

        sessions[packageName] = origPaths
        return true
    }

    override fun streamDataDir(packageName: String?): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank()) return null
        if (!dataAccessAllowed()) return null
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        if (sessionPaths(packageName) == null) return null
        return pipe("run-as", packageName, "tar", "-czf", "-", "-C", "/data/data/$packageName", ".")
    }

    override fun restoreDataDir(packageName: String?, tarStream: ParcelFileDescriptor?): Boolean {
        if (packageName.isNullOrBlank() || tarStream == null) return false
        if (!dataAccessAllowed()) return false
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        if (sessionPaths(packageName) == null) return false
        // Staged and checked first: run-as confines tar to the app's uid, but a link in the
        // archive could still aim a later entry at anything that uid can write.
        return VettedArchive.extract(tarStream, "/data/data/$packageName", packageName, TAG)
    }

    override fun restoreOriginal(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        val origPaths = sessionPaths(packageName) ?: return false

        val userId = callingUserId()
        if (packageName in pendingRegrantOnly) {
            val saved = loadSavedGrants(packageName)
            if (saved == null) {
                Log.w(TAG, "restoreOriginal retry for $packageName (user $userId): missing saved permission snapshot")
                return false
            }
            val result = PermissionSnapshot.regrant(packageName, userId, saved)
            Log.i(TAG, "retried re-grant for $packageName (user $userId): ${result.granted} of ${saved.size}")
            if (!result.ok) {
                Log.w(TAG, "failed to re-grant permissions for $packageName (user $userId): ${result.failed}")
                return false
            }
            pendingRegrantOnly.remove(packageName)
            sessions.remove(packageName)
            clearSavedGrants(packageName)
            origPaths.forEach { File(it).delete() }
            return true
        }

        val installed = runCatching { Android17Compat.getApplicationInfo(packageName, 0L, userId) != null }.getOrDefault(true)
        // What the patched build holds now, which includes anything the user changed during the
        // session. If a failed patch left the app uninstalled, what it held before the session.
        val granted = if (installed) {
            val resolved = PermissionSnapshot.capture(packageName, userId) ?: loadSavedGrants(packageName)
            if (resolved == null) {
                Log.w(TAG, "refusing restoreOriginal for $packageName (user $userId): could not capture permissions and no saved snapshot exists")
                return false
            }
            // Persist before uninstall so a retry or server restart after a failed reinstall keeps the snapshot.
            saveGrants(packageName, resolved)
            resolved
        } else {
            loadSavedGrants(packageName) ?: run {
                Log.w(TAG, "restoreOriginal for uninstalled $packageName (user $userId): no saved permission snapshot; reinstalling without re-grants")
                emptyList()
            }
        }
        val installedOk = (!installed || uninstallKeepData(packageName, userId)) && installViaSession(origPaths, userId)
        // Keep the originals and saved grants when it didn't work: they may be the only copy of the app left.
        if (!installedOk) {
            return false
        }
        val result = PermissionSnapshot.regrant(packageName, userId, granted)
        Log.i(TAG, "reinstalled $packageName for user $userId, re-granted ${result.granted} of ${granted.size} permissions it held")
        if (!result.ok) {
            Log.w(TAG, "failed to re-grant permissions for $packageName (user $userId): ${result.failed}")
            pendingRegrantOnly.add(packageName)
            return false
        }
        sessions.remove(packageName)
        clearSavedGrants(packageName)
        origPaths.forEach { File(it).delete() }
        return true
    }

    override fun streamOriginalApk(packageName: String?): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank()) return null
        // Stream the base APK (prefer explicit base.apk, fall back to first)
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        val saved = sessionPaths(packageName) ?: return null
        val origPath = saved.firstOrNull { it.endsWith("_orig_base.apk") } ?: saved.firstOrNull() ?: return null
        // Primary: open file directly via ParcelFileDescriptor — no exec, no cat
        return try {
            ParcelFileDescriptor.open(File(origPath), ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            Log.w(TAG, "streamOriginalApk direct open failed, falling back to cat", e)
            pipe("cat", origPath)
        }
    }

    override fun isTempDebugging(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        return sessionPaths(packageName) != null
    }

    override fun cleanupAllTempDebug() {
        // Sessions from a previous server run only exist as files, so collect those too.
        val fromDisk =
            tmpDir.listFiles()?.mapNotNull { f ->
                f.name.substringBefore("_orig_", "").takeIf { it.isNotEmpty() }
            }.orEmpty()
        for (pkg in (sessions.keys + fromDisk).toSet()) {
            restoreOriginal(pkg)
        }
        // Orphans from a previous server run. An original whose app is still patched is the only
        // way back to the signed build, so it is kept (sessionPaths() can still restore it).
        sweepStaleTempFiles()
    }
}
