package rikka.shizuku.server

import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IBackupRestorePlus
import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.compat.InstalledPackagesCompat
import af.shizuku.common.util.UserHandleCompat
import rikka.hidden.compat.ActivityManagerApis
import rikka.shizuku.server.api.IContentProviderUtils
import rikka.shizuku.server.util.InputValidationUtils
import rikka.shizuku.server.util.ShellExecutor
import rikka.shizuku.server.util.VettedArchive
import java.io.File
import java.io.InputStream

/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class BackupRestorePlusImpl(private val allowed: java.util.function.BooleanSupplier) : IBackupRestorePlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "BackupRestorePlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "BackupRestorePlus"
        // PackageManager.REQUESTED_PERMISSION_GRANTED = 2
        private const val REQUESTED_PERMISSION_GRANTED = 2

        private fun packageManagerService(): Any? = try {
            val binder = ServiceManager.getService("package") ?: return null
            Class.forName("android.content.pm.IPackageManager\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        } catch (e: Exception) {
            Log.w(TAG, "packageManagerService unavailable", e)
            null
        }

        /**
         * Code, data and cache bytes of [packageName] from `dumpsys diskstats`, which prints
         * parallel JSON arrays rather than a line per package.
         */
        internal fun parseDiskStats(dump: String, packageName: String): LongArray? {
            fun array(label: String): List<String>? =
                dump.lineSequence().firstOrNull { it.startsWith("$label: [") }
                    ?.substringAfter('[')?.substringBeforeLast(']')
                    ?.split(',')?.map { it.trim().trim('"') }
            val index = array("Package Names")?.indexOf(packageName) ?: return null
            if (index < 0) return null
            val sizes = listOf("App Sizes", "App Data Sizes", "Cache Sizes")
                .map { array(it)?.getOrNull(index)?.toLongOrNull() ?: -1L }
            return sizes.toLongArray()
        }
    }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: android.content.pm.PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    /**
     * The caller's shared storage, or null when this process can't reach it: falling back to
     * /sdcard would read or overwrite the owner's files for a work profile or second user.
     */
    private fun sharedStorageRoot(): String? {
        val userId = callingUserId()
        if (userId == 0) return "/sdcard"
        return "/storage/emulated/$userId".takeIf { File(it, "Android").canRead() }
    }

    private fun appExternalDir(kind: String, packageName: String?): File? =
        sharedStorageRoot()?.let { File("$it/Android/$kind/$packageName") }?.takeIf { it.exists() }

    // Reads and discards a stream on a daemon thread, so a chatty child process can't
    // fill its stderr/stdout pipe buffer and deadlock the copy we actually care about.
    private fun drainQuietly(stream: InputStream) {
        Thread {
            try { stream.use { val buf = ByteArray(4096); while (it.read(buf) >= 0) { /* discard */ } } }
            catch (_: Exception) {}
        }.also { it.isDaemon = true }.start()
    }

    private fun pipe(vararg args: String): ParcelFileDescriptor? = try {
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        Thread {
            try {
                // Nobody reads stderr; an undrained pipe past ~64KB would hang the child and the reader.
                val proc = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.to(java.io.File("/dev/null"))).start()
                try {
                    // stderr must be drained separately — it can't be merged into stdout
                    // here because stdout is the tar data stream we forward to the caller.
                    drainQuietly(proc.errorStream)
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

    // ── Package Inventory ─────────────────────────────────────────────────────

    override fun listInstalledPackages(includeSystem: Boolean): List<Bundle> {
        val userId = callingUserId()
        // Primary: InstalledPackagesCompat — works on Android 17 without exec
        try {
            val packages = InstalledPackagesCompat.getInstalledPackagesNoThrow(0L, userId)
            if (packages.isNotEmpty()) {
                return packages
                    .filter { pi -> includeSystem || (pi.applicationInfo?.flags?.and(android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0) }
                    .map { pi ->
                        val ai = pi.applicationInfo
                        val flags = ai?.flags ?: 0
                        Bundle().apply {
                            putString("packageName", pi.packageName)
                            putString("versionName", pi.versionName ?: "")
                            putLong("versionCode", versionCodeOf(pi))
                            putString("sourceDir", ai?.sourceDir)
                            putString("dataDir", ai?.dataDir)
                            putInt("uid", ai?.uid ?: -1)
                            putInt("targetSdk", ai?.targetSdkVersion ?: -1)
                            putBoolean("isSystem", flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
                            putBoolean("isDebuggable", flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                            putBoolean("allowBackup", flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
                            // An app is "frozen" when it is disabled for this user (pm disable-user).
                            putBoolean("isFrozen", ai?.enabled == false)
                        }
                    }
            }
        } catch (e: Exception) {
            Log.w(TAG, "listInstalledPackages IPC failed, falling back to exec", e)
        }
        // Fallback: pm list packages — get disabled set once for isFrozen, versionName/allowBackup
        // are unavailable without per-package queries in this path so left as safe defaults.
        // --user: without it pm walks every user and errors on profiles shell can't access
        // (Samsung Secure Folder, user 150), and other users' packages would mix in.
        val user = callingUserId().toString()
        val disabledPkgs = try {
            ShellExecutor.exec("pm", "list", "packages", "-d", "--user", user).lines()
                .map { it.removePrefix("package:").trim() }.toHashSet()
        } catch (_: Exception) { emptySet<String>() }
        val args = if (includeSystem)
            arrayOf("pm", "list", "packages", "-f", "--show-versioncode", "--user", user)
        else
            arrayOf("pm", "list", "packages", "-f", "--show-versioncode", "-3", "--user", user)
        val output = ShellExecutor.exec(*args)
        val result = mutableListOf<Bundle>()
        for (line in output.lines()) {
            val pkgSection = line.removePrefix("package:").trim()
            val eqIdx = pkgSection.lastIndexOf('=')
            if (eqIdx < 0) continue
            val apkPath = pkgSection.substring(0, eqIdx)
            val rest = pkgSection.substring(eqIdx + 1)
            val parts = rest.split(" ")
            val packageName = parts[0]
            val versionCode = parts.find { it.startsWith("versionCode:") }
                ?.removePrefix("versionCode:")?.toLongOrNull() ?: -1L
            result.add(Bundle().apply {
                putString("packageName", packageName)
                putString("versionName", "")
                putLong("versionCode", versionCode)
                putString("sourceDir", apkPath)
                putBoolean("isSystem", apkPath.startsWith("/system/") || apkPath.startsWith("/product/") || apkPath.startsWith("/vendor/"))
                putBoolean("allowBackup", true)
                putBoolean("isFrozen", packageName in disabledPkgs)
            })
        }
        return result
    }

    override fun getApkPaths(packageName: String?): List<String> {
        if (packageName.isNullOrBlank()) return emptyList()
        val userId = callingUserId()
        // Primary: ApplicationInfo.sourceDir + splitSourceDirs
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, userId)
            if (ai != null) {
                val paths = mutableListOf<String>()
                ai.sourceDir?.let { paths.add(it) }
                ai.splitSourceDirs?.forEach { paths.add(it) }
                if (paths.isNotEmpty()) return paths
            }
        } catch (e: Exception) {
            Log.w(TAG, "getApkPaths IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm path parse
        return ShellExecutor.exec("pm", "path", packageName).lines()
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
    }

    override fun streamApk(packageName: String?): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank()) return null
        val paths = getApkPaths(packageName)
        val base = paths.firstOrNull { !it.contains("split_") } ?: paths.firstOrNull() ?: return null
        return try {
            ParcelFileDescriptor.open(File(base), ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            Log.w(TAG, "streamApk direct open failed for $base, falling back to cat", e)
            pipe("cat", base)
        }
    }

    override fun getAppDataSize(packageName: String?): Bundle {
        val b = Bundle()
        if (packageName.isNullOrBlank()) return b
        // diskstats only measures the owner's apps.
        if (callingUserId() != 0) return b
        val sizes = parseDiskStats(ShellExecutor.exec("dumpsys", "diskstats"), packageName) ?: return b
        b.putLong("codeBytes", sizes[0])
        b.putLong("dataBytes", sizes[1])
        b.putLong("cacheBytes", sizes[2])
        return b
    }

    // ── Pre-backup / Pre-restore Utilities ───────────────────────────────────

    override fun forceStop(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // Primary: ActivityManagerApis.forceStopPackage — works at shell UID
        val userId = callingUserId()
        return try {
            ActivityManagerApis.forceStopPackage(packageName, userId)
            true
        } catch (e: Exception) {
            Log.w(TAG, "forceStop IPC failed for $packageName, falling back", e)
            InputValidationUtils.isValidPackageName(packageName) &&
                ShellExecutor.execCode("am", "force-stop", "--user", userId.toString(), packageName) == 0
        }
    }

    override fun clearAppData(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        // Wiping a boot-critical package (settings/provider/setup) can leave the device unable to boot
        if (BootCriticalPackages.refuse(TAG, "clearAppData", packageName, userId)) return false
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        // Primary: IPackageManager.clearApplicationUserData with blocking observer
        try {
            val pm = packageManagerService() ?: error("no package service")
            val latch = java.util.concurrent.CountDownLatch(1)
            val succeeded = java.util.concurrent.atomic.AtomicBoolean(false)
            // Parcel.writeStrongBinder() requires a real android.os.Binder — Proxy.newProxyInstance
            // implementing IBinder can't be marshaled cross-process, causing the call to throw.
            // IPackageDataObserver: onRemoveCompleted(String packageName, boolean succeeded) at FIRST_CALL_TRANSACTION.
            val observer = object : android.os.Binder() {
                init { attachInterface(null, "android.content.pm.IPackageDataObserver") }
                override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                    return when (code) {
                        IBinder.FIRST_CALL_TRANSACTION -> {
                            data.enforceInterface("android.content.pm.IPackageDataObserver")
                            data.readString() // packageName (unused)
                            succeeded.set(data.readInt() != 0) // boolean succeeded
                            latch.countDown()
                            reply?.writeNoException()
                            true
                        }
                        else -> super.onTransact(code, data, reply, flags)
                    }
                }
            }
            invokeClearUserData(pm, packageName, observer, userId)
            // The wipe is under way: after a timeout, running a second one would not help.
            return latch.await(30, java.util.concurrent.TimeUnit.SECONDS) && succeeded.get()
        } catch (e: Exception) {
            Log.w(TAG, "clearAppData IPC failed for $packageName, falling back", e)
        }
        // --user: without it pm clears the owner's copy.
        return ShellExecutor.execCode("pm", "clear", "--user", userId.toString(), packageName) == 0
    }

    // ── ADB Backup / Restore ──────────────────────────────────────────────────

    override fun backupAppData(
        packageName: String?,
        includeApk: Boolean,
        includeShared: Boolean
    ): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank()) return null
        // A "package name" like -all or -shared would be read by bu as an option.
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        if (Build.VERSION.SDK_INT >= 32) return null
        val cmd = mutableListOf("bu", "backup")
        if (!includeApk) cmd += "-noapk"
        if (!includeShared) cmd += "-noshared"
        cmd += packageName
        return pipe(*cmd.toTypedArray())
    }

    override fun restoreAppData(backupStream: ParcelFileDescriptor?): Boolean {
        if (backupStream == null) return false
        if (Build.VERSION.SDK_INT >= 32) {
            runCatching { backupStream.close() }
            return false
        }
        return try {
            // Unread output would fill the pipe and block waitFor() on this binder thread.
            val proc = ProcessBuilder("bu", "restore")
                .redirectOutput(ProcessBuilder.Redirect.to(java.io.File("/dev/null"))).redirectError(ProcessBuilder.Redirect.to(java.io.File("/dev/null"))).start()
            Thread {
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(backupStream).use { src ->
                        proc.outputStream.use { dst -> src.copyTo(dst) }
                    }
                } catch (_: Exception) {
                    proc.outputStream.runCatching { close() }
                }
            }.also { it.isDaemon = true }.start()
            proc.waitFor() == 0
        } catch (_: Exception) {
            // The writer thread never started, so nobody else closes the stream.
            runCatching { backupStream.close() }
            false
        }
    }

    // ── External Storage Backup / Restore ─────────────────────────────────────

    override fun backupExternalData(packageName: String?): ParcelFileDescriptor? {
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        val dir = appExternalDir("data", packageName) ?: return null
        return pipe("tar", "-czf", "-", "-C", dir.path, ".")
    }

    override fun restoreExternalData(packageName: String?, tarStream: ParcelFileDescriptor?): Boolean {
        if (!InputValidationUtils.isValidPackageName(packageName) || tarStream == null) return false
        // Staged and checked before anything is extracted: see VettedArchive.
        val root = sharedStorageRoot()
        if (root == null) {
            runCatching { tarStream.close() }
            return false
        }
        return VettedArchive.extract(tarStream, "$root/Android/data/$packageName", null, TAG)
    }

    // ── Streaming APK Install ─────────────────────────────────────────────────

    override fun createInstallSession(packageName: String?): Int {
        // No -g: it granted the restored app every runtime permission it requests. A backup tool
        // puts back the saved set with getPermissionState() / restorePermissions().
        // --user: without it pm installs for every user and profile.
        val output = ShellExecutor.exec("pm", "install-create", "--user", callingUserId().toString())
        val match = Regex("\\[(\\d+)]").find(output)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    override fun writeApkToSession(
        sessionId: Int,
        splitName: String?,
        apkData: ParcelFileDescriptor?
    ): Boolean {
        if (sessionId < 0 || apkData == null) return false
        val name = if (splitName.isNullOrBlank()) "base.apk" else splitName
        var staged: File? = null
        return try {
            ParcelFileDescriptor.AutoCloseInputStream(apkData).use { src ->
                // pm needs the size up front to read stdin; a pipe has none, so stage it first.
                val size = apkData.statSize
                if (size > 0) {
                    pipeIntoSession(sessionId, name, size, src)
                } else {
                    val file = File.createTempFile("splus-apk-", ".apk", VettedArchive.STAGING_DIR)
                    staged = file
                    file.outputStream().use { src.copyTo(it) }
                    file.inputStream().use { pipeIntoSession(sessionId, name, file.length(), it) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "writeApkToSession failed for session $sessionId", e)
            false
        } finally {
            staged?.delete()
        }
    }

    private fun pipeIntoSession(sessionId: Int, name: String, size: Long, source: InputStream): Boolean {
        val devNull = ProcessBuilder.Redirect.to(File("/dev/null"))
        val proc = ProcessBuilder("pm", "install-write", "-S", size.toString(), sessionId.toString(), name, "-")
            .redirectOutput(devNull).redirectError(devNull).start()
        return try {
            // pm giving up early breaks the pipe; its exit code says so.
            runCatching { proc.outputStream.use { source.copyTo(it) } }
            proc.waitFor() == 0
        } finally {
            proc.destroy()
        }
    }

    override fun commitInstallSession(sessionId: Int): Boolean {
        if (sessionId < 0) return false
        return ShellExecutor.execCode("pm", "install-commit", sessionId.toString()) == 0
    }

    override fun abandonInstallSession(sessionId: Int) {
        if (sessionId < 0) return
        ShellExecutor.execCode("pm", "install-abandon", sessionId.toString())
    }

    // ── Permission State ──────────────────────────────────────────────────────

    override fun getPermissionState(packageName: String?): List<Bundle> {
        if (packageName.isNullOrBlank()) return emptyList()
        val userId = callingUserId()
        // Primary: PackageInfo with GET_PERMISSIONS — all runtime perms + grant flags
        try {
            val info = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS.toLong(), userId)
            if (info != null) {
                val perms = info.requestedPermissions ?: return emptyList()
                val flags = info.requestedPermissionsFlags ?: IntArray(perms.size)
                return perms.mapIndexed { i, perm ->
                    Bundle().apply {
                        putString("name", perm)
                        putBoolean("granted", flags.getOrElse(i) { 0 } and REQUESTED_PERMISSION_GRANTED != 0)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getPermissionState IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        val output = ShellExecutor.exec("pm", "dump", packageName)
        val result = mutableListOf<Bundle>()
        var inGranted = false; var inRequested = false
        val granted = mutableSetOf<String>()
        val allRuntime = mutableSetOf<String>()
        for (line in output.lines()) {
            val t = line.trim()
            when {
                t == "requested permissions:" -> { inRequested = true; inGranted = false }
                t == "install permissions:" -> { inRequested = false; inGranted = false }
                t == "runtime permissions:" || t == "granted permissions:" -> { inRequested = false; inGranted = true }
                inRequested && (t.startsWith("android.permission.") || t.contains(".permission.")) -> allRuntime.add(t)
                inGranted && t.contains(".permission.") && t.contains(":") -> {
                    val name = t.substringBefore(":").trim()
                    if (t.contains("granted=true")) granted.add(name)
                }
            }
        }
        for (perm in allRuntime) {
            result.add(Bundle().apply { putString("name", perm); putBoolean("granted", perm in granted) })
        }
        return result
    }

    override fun restorePermissions(packageName: String?, permissions: List<Bundle>?): Int {
        if (packageName.isNullOrBlank() || permissions.isNullOrEmpty()) return 0
        val userId = callingUserId()
        var count = 0
        for (perm in permissions) {
            val name = perm.getString("name") ?: continue
            if (!perm.getBoolean("granted", false)) continue
            // Only the manager's consent flow grants Shizuku access itself.
            if (ServerConstants.isApiPermission(name)) continue
            // Primary: Android17Compat.grantRuntimePermission — handles Android 17 deviceId
            try {
                Android17Compat.grantRuntimePermission(packageName, name, userId)
                count++
            } catch (_: Exception) {
                if (ShellExecutor.execCode("pm", "grant", "--user", userId.toString(), packageName, name) == 0) count++
            }
        }
        return count
    }

    // ── BackupManager (bmgr) ──────────────────────────────────────────────────

    override fun isBackupEnabled(): Boolean {
        val out = ShellExecutor.exec("bmgr", "enabled")
        return out.contains("enabled") && !out.contains("disabled")
    }

    override fun requestBmgrBackup(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // A name such as --all would widen what backupnow runs.
        if (!InputValidationUtils.isValidPackageName(packageName)) return false
        val userId = callingUserId()
        // bmgr takes --user from Android 10; before that only the owner can be named.
        if (userId != 0 && Build.VERSION.SDK_INT < 29) return false
        val args = mutableListOf("bmgr")
        if (userId != 0) args += listOf("--user", userId.toString())
        // "bmgr backup" only marks data as changed; backupnow runs it and reports the result.
        args += listOf("backupnow", packageName)
        return ShellExecutor.execLong(10 * 60_000L, *args.toTypedArray()).lineSequence()
            .any { it.trim() == "Package $packageName with result: Success" }
    }

    override fun listBmgrBackupSets(): List<Bundle> {
        val result = mutableListOf<Bundle>()
        for (line in ShellExecutor.exec("bmgr", "list", "sets").lines()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val parts = t.split("\\s+".toRegex(), 2)
            if (parts.size < 2) continue
            result.add(Bundle().apply { putString("token", parts[0]); putString("name", parts[1]) })
        }
        return result
    }

    override fun getActiveBackupTransport(): String {
        return ShellExecutor.exec("bmgr", "list", "transports").lines()
            .firstOrNull { it.trimStart().startsWith("*") }
            ?.trim()?.removePrefix("*")?.trim() ?: ""
    }

    // ── Settings Backup / Restore ─────────────────────────────────────────────

    override fun dumpSettings(namespace: String?): Bundle {
        val b = Bundle()
        val ns = when (namespace?.lowercase()) {
            "global", "secure", "system" -> namespace.lowercase()
            else -> return b
        }
        for (line in ShellExecutor.exec(*settingsCommand(ns, "list", ns)).lines()) {
            val eq = line.indexOf('=')
            if (eq > 0) b.putString(line.substring(0, eq).trim(), line.substring(eq + 1))
        }
        return b
    }

    // Global settings are device-wide; secure and system ones belong to a user.
    private fun settingsCommand(namespace: String, vararg args: String): Array<String> {
        val user = if (namespace == "global") emptyList() else listOf("--user", callingUserId().toString())
        return (listOf("settings") + user + args).toTypedArray()
    }

    override fun restoreSettings(namespace: String?, settings: Bundle?): Int {
        val ns = when (namespace?.lowercase()) {
            "global", "secure", "system" -> namespace.lowercase()
            else -> return 0
        }
        if (settings == null || settings.isEmpty) return 0
        // A backup can come from another device or a half-set-up one; never restore setup state.
        for (key in settings.keySet().toList()) {
            if (BootCriticalSettings.refuse(TAG, ns, key, settings.getString(key))) settings.remove(key)
        }
        // Primary: ContentProvider PUT for each key
        var count = 0
        try {
            val userId = callingUserId()
            val provider = ActivityManagerApis.getContentProviderExternal(
                "settings", userId, null, "com.android.shell"
            )
            if (provider != null) {
                for (key in settings.keySet()) {
                    val value = settings.getString(key) ?: continue
                    try {
                        val extras = android.os.Bundle().apply {
                            putString("value", value)
                            // Without it the provider writes to the server's own user.
                            putInt("_user", userId)
                        }
                        IContentProviderUtils.callCompat(provider, null, "settings", "PUT_$ns", key, extras)
                        count++
                    } catch (_: Exception) {}
                }
                return count
            }
        } catch (e: Exception) {
            Log.w(TAG, "restoreSettings ContentProvider failed, falling back to exec", e)
        }
        // Fallback: settings put exec
        for (key in settings.keySet()) {
            val value = settings.getString(key) ?: continue
            if (ShellExecutor.execCode(*settingsCommand(ns, "put", ns, key, value)) == 0) count++
        }
        return count
    }

    // ── OBB Data Backup / Restore ─────────────────────────────────────────────

    override fun backupObbData(packageName: String?): ParcelFileDescriptor? {
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        val dir = appExternalDir("obb", packageName) ?: return null
        return pipe("tar", "-czf", "-", "-C", dir.path, ".")
    }

    override fun restoreObbData(packageName: String?, tarStream: ParcelFileDescriptor?): Boolean {
        if (!InputValidationUtils.isValidPackageName(packageName) || tarStream == null) return false
        val root = sharedStorageRoot()
        if (root == null) {
            runCatching { tarStream.close() }
            return false
        }
        return VettedArchive.extract(tarStream, "$root/Android/obb/$packageName", null, TAG)
    }

    // ── Detailed Package Metadata ─────────────────────────────────────────────

    override fun getPackageMetadata(packageName: String?): Bundle {
        val b = Bundle()
        if (packageName.isNullOrBlank()) return b
        val userId = callingUserId()
        // Primary: PackageInfo + ApplicationInfo via Binder IPC
        try {
            val pi = Android17Compat.getPackageInfo(packageName, 0L, userId)
            val ai = pi?.applicationInfo ?: Android17Compat.getApplicationInfo(packageName, 0L, userId)
            if (pi != null || ai != null) {
                ai?.let { a ->
                    b.putInt("uid", a.uid)
                    b.putString("dataDir", a.dataDir)
                    b.putString("nativeLibDir", a.nativeLibraryDir)
                    b.putBoolean("isDebuggable", (a.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
                    b.putBoolean("allowBackup", (a.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP) != 0)
                    b.putBoolean("isSystem", (a.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
                }
                pi?.let { p ->
                    b.putString("versionName", p.versionName)
                    b.putLong("versionCode", versionCodeOf(p))
                    b.putString("firstInstallTime", p.firstInstallTime.toString())
                    b.putString("lastUpdateTime", p.lastUpdateTime.toString())
                    b.putInt("targetSdk", p.applicationInfo?.targetSdkVersion ?: -1)
                    b.putInt("minSdk", p.applicationInfo?.minSdkVersion ?: -1)
                }
                return b
            }
        } catch (e: Exception) {
            Log.w(TAG, "getPackageMetadata IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        val dump = ShellExecutor.exec("pm", "dump", packageName)
        if (dump.isBlank()) return b
        for (line in dump.lines()) {
            val t = line.trim()
            when {
                t.startsWith("userId=") -> b.putInt("uid", t.removePrefix("userId=").trim().toIntOrNull() ?: -1)
                t.startsWith("versionName=") -> b.putString("versionName", t.removePrefix("versionName=").trim())
                t.startsWith("dataDir=") -> b.putString("dataDir", t.removePrefix("dataDir=").trim())
                t.startsWith("nativeLibraryDir=") -> b.putString("nativeLibDir", t.removePrefix("nativeLibraryDir=").trim())
                t.startsWith("firstInstallTime=") -> b.putString("firstInstallTime", t.removePrefix("firstInstallTime=").trim())
                t.startsWith("lastUpdateTime=") -> b.putString("lastUpdateTime", t.removePrefix("lastUpdateTime=").trim())
                t.startsWith("versionCode=") || t.contains("versionCode=") -> {
                    Regex("versionCode=(\\d+)").find(t)?.groupValues?.get(1)?.toLongOrNull()?.let { b.putLong("versionCode", it) }
                    Regex("targetSdk=(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { b.putInt("targetSdk", it) }
                    Regex("minSdk=(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { b.putInt("minSdk", it) }
                }
                t.startsWith("pkgFlags=") || t.startsWith("flags=") -> {
                    b.putBoolean("isDebuggable", t.contains("DEBUGGABLE"))
                    b.putBoolean("allowBackup", t.contains("ALLOW_BACKUP"))
                    b.putBoolean("isSystem", t.contains("SYSTEM"))
                }
            }
        }
        return b
    }

    // ── Split APK Streaming ───────────────────────────────────────────────────

    override fun listApkSplits(packageName: String?): List<Bundle> {
        if (packageName.isNullOrBlank()) return emptyList()
        return getApkPaths(packageName).mapNotNull { path ->
            val file = File(path)
            if (!file.exists()) return@mapNotNull null
            Bundle().apply {
                putString("fileName", file.name)
                putString("path", path)
                putLong("size", file.length())
            }
        }
    }

    override fun streamApkSplit(packageName: String?, fileName: String?): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank() || fileName.isNullOrBlank()) return null
        val validPath = getApkPaths(packageName).firstOrNull { File(it).name == fileName } ?: return null
        return try {
            ParcelFileDescriptor.open(File(validPath), ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            Log.w(TAG, "streamApkSplit direct open failed for $validPath, falling back to cat", e)
            pipe("cat", validPath)
        }
    }

    // ── App Freeze / Unfreeze ─────────────────────────────────────────────────

    private fun setApplicationEnabledSetting(packageName: String, state: Int): Boolean {
        return try {
            val pm = packageManagerService() ?: error("no package service")
            val method = pm.javaClass.methods.firstOrNull { it.name == "setApplicationEnabledSetting" }
                ?: error("setApplicationEnabledSetting not found")
            method.invoke(pm, packageName, state, 0, callingUserId(), "com.android.shell")
            true
        } catch (e: Exception) {
            Log.w(TAG, "setApplicationEnabledSetting IPC failed for $packageName state=$state", e)
            false
        }
    }

    override fun freezeApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        if (BootCriticalPackages.refuse(TAG, "freezeApp", packageName, userId)) return false
        // COMPONENT_ENABLED_STATE_DISABLED_USER = 3
        if (setApplicationEnabledSetting(packageName, 3)) return true
        return InputValidationUtils.isValidPackageName(packageName) &&
            ShellExecutor.execCode("pm", "disable-user", "--user", userId.toString(), packageName) == 0
    }

    override fun unfreezeApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // COMPONENT_ENABLED_STATE_DEFAULT = 0
        if (setApplicationEnabledSetting(packageName, 0)) return true
        return InputValidationUtils.isValidPackageName(packageName) &&
            ShellExecutor.execCode("pm", "enable", "--user", callingUserId().toString(), packageName) == 0
    }

    override fun isAppFrozen(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // Primary: ApplicationInfo.enabled — direct Binder IPC
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            if (ai != null) return !ai.enabled
        } catch (e: Exception) {
            Log.w(TAG, "isAppFrozen IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse — "enabled=3" = DISABLED_USER, "enabled=2" = DISABLED
        return ShellExecutor.exec("pm", "dump", packageName).lines().any { line ->
            val t = line.trim()
            t.startsWith("enabled=") && (t.contains("=3") || t.contains("=2"))
        }
    }

    // ── SMS Restore ───────────────────────────────────────────────────────────

    override fun insertSmsMessages(messages: List<Bundle>?): Int {
        if (messages.isNullOrEmpty()) return 0
        val smsUri = android.net.Uri.parse("content://sms")
        val smsAuthority = "sms"
        val userId = callingUserId()
        // Primary: IContentProvider.insert() via Binder — no exec needed
        val provider = try {
            ActivityManagerApis.getContentProviderExternal(smsAuthority, userId, null, "com.android.shell")
        } catch (_: Exception) { null }

        var count = 0
        for (msg in messages) {
            val address = msg.getString("address") ?: continue
            val body    = msg.getString("body") ?: continue
            val date    = msg.getLong("date", System.currentTimeMillis())
            val type    = msg.getInt("type", 1)
            val read    = msg.getInt("read", 1)

            if (provider != null) {
                val cv = android.content.ContentValues().apply {
                    put("address", address)
                    put("body", body)
                    put("date", date)
                    put("type", type)
                    put("read", read)
                }
                val inserted = insertViaProvider(provider, smsUri, cv)
                if (inserted != null) {
                    // A refused write (the shell's WRITE_SMS app op is "ignore" by default) still
                    // returns a URI, with row id 0.
                    if (inserted.lastPathSegment != "0") count++
                    continue
                }
            }
            // Fallback: content insert exec. It prints nothing either way, so count the rows.
            val before = countSmsRows(userId, date, type)
            ShellExecutor.execCode(
                "content", "insert", "--uri", "content://sms", "--user", userId.toString(),
                "--bind", "address:s:$address", "--bind", "body:s:$body",
                "--bind", "date:l:$date", "--bind", "type:i:$type", "--bind", "read:i:$read"
            )
            if (countSmsRows(userId, date, type) > before) count++
        }
        return count
    }

    /** The URI the provider answered with, or null when no insert overload could be called. */
    private fun insertViaProvider(
        provider: Any,
        uri: android.net.Uri,
        values: android.content.ContentValues,
    ): android.net.Uri? = runCatching {
        provider.javaClass.methods.filter { it.name == "insert" }.firstNotNullOfOrNull { m ->
            runCatching {
                val types = m.parameterTypes
                when {
                    types.size == 4 && types[0] == String::class.java ->
                        m.invoke(provider, "com.android.shell", null, uri, values)
                    types.size == 4 && Build.VERSION.SDK_INT >= 31 -> m.invoke(
                        provider,
                        android.content.AttributionSource.Builder(android.system.Os.getuid())
                            .setPackageName("com.android.shell").build(),
                        uri, values, null
                    )
                    types.size == 3 -> m.invoke(provider, "com.android.shell", uri, values)
                    else -> null
                } as? android.net.Uri
            }.getOrNull()
        }
    }.getOrNull()

    private fun countSmsRows(userId: Int, date: Long, type: Int): Int =
        ShellExecutor.exec(
            "content", "query", "--uri", "content://sms", "--user", userId.toString(),
            "--projection", "_id", "--where", "date=$date AND type=$type"
        ).lineSequence().count { it.startsWith("Row:") }

    // ── Permission Management ─────────────────────────────────────────────────

    override fun revokeRuntimePermission(packageName: String?, permission: String?): Boolean {
        if (packageName.isNullOrBlank() || permission.isNullOrBlank()) return false
        // Only the manager's consent flow grants or revokes Shizuku access itself.
        if (ServerConstants.isApiPermission(permission)) return false
        return try {
            Android17Compat.revokeRuntimePermission(packageName, permission, callingUserId())
            true
        } catch (e: Exception) {
            Log.w(TAG, "revokeRuntimePermission IPC failed for $packageName/$permission, falling back", e)
            ShellExecutor.execCode("pm", "revoke", "--user", callingUserId().toString(), packageName, permission) == 0
        }
    }

    override fun grantRuntimePermission(packageName: String?, permission: String?): Boolean {
        if (packageName.isNullOrBlank() || permission.isNullOrBlank()) return false
        // Only the manager's consent flow grants or revokes Shizuku access itself.
        if (ServerConstants.isApiPermission(permission)) return false
        return try {
            Android17Compat.grantRuntimePermission(packageName, permission, callingUserId())
            true
        } catch (e: Exception) {
            Log.w(TAG, "grantRuntimePermission IPC failed for $packageName/$permission, falling back", e)
            ShellExecutor.execCode("pm", "grant", "--user", callingUserId().toString(), packageName, permission) == 0
        }
    }
}
