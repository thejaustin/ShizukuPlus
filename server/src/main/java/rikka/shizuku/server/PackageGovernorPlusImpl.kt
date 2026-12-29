package rikka.shizuku.server

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IPackageGovernorPlus
import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.UserHandleCompat
import rikka.shizuku.server.util.InputValidationUtils
import rikka.shizuku.server.util.ShellExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class PackageGovernorPlusImpl(
    private val allowed: java.util.function.BooleanSupplier,
    private val leases: () -> SuspensionLeases,
) : IPackageGovernorPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "PackageGovernorPlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "PackageGovernorPlus"
        // PackageManager.REQUESTED_PERMISSION_GRANTED = 2
        private const val REQUESTED_PERMISSION_GRANTED = 2
    }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    private fun packageManagerService(): Any? = try {
        val binder = ServiceManager.getService("package") ?: return null
        Class.forName("android.content.pm.IPackageManager\$Stub")
            .getDeclaredMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
    } catch (_: Exception) { null }

    override fun grantPermission(packageName: String?, permission: String?): Boolean {
        if (packageName.isNullOrBlank() || permission.isNullOrBlank()) return false
        // Only the manager's consent flow grants or revokes Shizuku access itself.
        if (ServerConstants.isApiPermission(permission)) return false
        // Primary: Binder IPC via Android17Compat — handles Android 17 deviceId parameter
        return try {
            Android17Compat.grantRuntimePermission(packageName, permission, callingUserId())
            true
        } catch (e: Exception) {
            Log.w(TAG, "grantPermission IPC failed for $packageName/$permission, falling back", e)
            ShellExecutor.execBool("pm", "grant", "--user", callingUserId().toString(), packageName, permission)
        }
    }

    override fun revokePermission(packageName: String?, permission: String?): Boolean {
        if (packageName.isNullOrBlank() || permission.isNullOrBlank()) return false
        // Only the manager's consent flow grants or revokes Shizuku access itself.
        if (ServerConstants.isApiPermission(permission)) return false
        return try {
            Android17Compat.revokeRuntimePermission(packageName, permission, callingUserId())
            true
        } catch (e: Exception) {
            Log.w(TAG, "revokePermission IPC failed for $packageName/$permission, falling back", e)
            ShellExecutor.execBool("pm", "revoke", "--user", callingUserId().toString(), packageName, permission)
        }
    }

    override fun getGrantedPermissions(packageName: String?): List<String> {
        if (packageName.isNullOrBlank()) return emptyList()
        // Primary: PackageInfo.requestedPermissionsFlags filtered by REQUESTED_PERMISSION_GRANTED
        try {
            val info = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS.toLong(), callingUserId())
            if (info != null) {
                val perms = info.requestedPermissions ?: return emptyList()
                val flags = info.requestedPermissionsFlags ?: IntArray(perms.size)
                return perms.filterIndexed { i, _ ->
                    flags.getOrElse(i) { 0 } and REQUESTED_PERMISSION_GRANTED != 0
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getGrantedPermissions IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        return try {
            val output = ShellExecutor.exec("pm", "dump", packageName)
            val granted = mutableListOf<String>()
            var inGrantedSection = false
            for (line in output.lines()) {
                val trimmed = line.trim()
                when {
                    trimmed == "granted permissions:" -> inGrantedSection = true
                    inGrantedSection && trimmed.startsWith("android.permission.") -> granted.add(trimmed)
                    inGrantedSection && !trimmed.startsWith("android.") && trimmed.isNotEmpty() -> inGrantedSection = false
                }
            }
            granted
        } catch (_: Exception) { emptyList() }
    }

    override fun uninstallForUser(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        if (BootCriticalPackages.refuse(TAG, "uninstallForUser", packageName, userId)) return false
        // Primary: IPackageManager.deletePackageAsUser — shell UID has DELETE_PACKAGES
        try {
            val pm = packageManagerService() ?: error("no package service")
            // As "pm uninstall --user" does: without DELETE_SYSTEM_APP (4) a system app's updates
            // are rolled back for every user instead of the app being removed for this one.
            val info = Android17Compat.getApplicationInfo(packageName, 0L, userId) ?: error("not installed")
            val deleteFlags = if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) 4 else 0
            val latch = CountDownLatch(1)
            var deleteResult = -1
            // Parcel.writeStrongBinder() requires a real android.os.Binder — a Proxy implementing
            // IBinder can't be marshaled cross-process and makes all runCatching blocks return false.
            // IPackageDeleteObserver has one method (packageDeleted) at FIRST_CALL_TRANSACTION.
            val observer = object : android.os.Binder() {
                init { attachInterface(null, "android.content.pm.IPackageDeleteObserver") }
                override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                    return when (code) {
                        IBinder.FIRST_CALL_TRANSACTION -> { // packageDeleted(String packageName, int returnCode)
                            data.enforceInterface("android.content.pm.IPackageDeleteObserver")
                            data.readString() // packageName (unused)
                            deleteResult = data.readInt()
                            latch.countDown()
                            reply?.writeNoException()
                            true
                        }
                        else -> super.onTransact(code, data, reply, flags)
                    }
                }
            }
            val wrapped = asAidlInterface("android.content.pm.IPackageDeleteObserver", observer)
            val invoked = pm.javaClass.methods
                .filter { it.name == "deletePackageAsUser" }
                .any { m ->
                    runCatching {
                        when (m.parameterTypes.size) {
                            4 -> m.invoke(pm, packageName, wrapped, userId, deleteFlags)
                            // versionCode -1: PackageManager.VERSION_CODE_HIGHEST
                            5 -> m.invoke(pm, packageName, -1, wrapped, userId, deleteFlags)
                            else -> return@any false
                        }
                        true
                    }.getOrDefault(false)
                }
            if (invoked) {
                latch.await(15, TimeUnit.SECONDS)
                if (deleteResult == 1) return true // DELETE_SUCCEEDED = 1
            }
        } catch (e: Exception) {
            Log.w(TAG, "uninstallForUser IPC failed for $packageName, falling back", e)
        }
        return ShellExecutor.execBool("pm", "uninstall", "--user", callingUserId().toString(), packageName)
    }

    override fun restoreSystemApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        // Primary: IPackageManager.installExistingPackageAsUser — no callback needed
        try {
            val pm = packageManagerService() ?: error("no package service")
            val methods = pm.javaClass.methods.filter { it.name == "installExistingPackageAsUser" }
            for (m in methods) {
                val result = runCatching {
                    when (m.parameterTypes.size) {
                        2 -> m.invoke(pm, packageName, userId) as? Int
                        3 -> m.invoke(pm, packageName, userId, 0) as? Int
                        4 -> m.invoke(pm, packageName, userId, 0, 1) as? Int
                        // API 29+: flags INSTALL_ALL_WHITELIST_RESTRICTED_PERMISSIONS, as pm does
                        5 -> m.invoke(pm, packageName, userId, 0x00400000, 0, null) as? Int
                        else -> null
                    }
                }.getOrNull()
                if (result == 1) return true // INSTALL_SUCCEEDED
            }
        } catch (e: Exception) {
            Log.w(TAG, "restoreSystemApp IPC failed for $packageName, falling back", e)
        }
        return ShellExecutor.execBool("pm", "install-existing", "--user", callingUserId().toString(), packageName)
    }

    override fun suspendApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        if (BootCriticalPackages.refuse(TAG, "suspendApp", packageName, userId)) return false
        if (!PackageSuspender.set(packageName, userId, true)) return false
        // Suspended for good now, so a lease running out must not undo it.
        leases().forget(packageName, userId)
        return true
    }

    override fun unsuspendApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val userId = callingUserId()
        if (!PackageSuspender.set(packageName, userId, false)) return false
        leases().forget(packageName, userId)
        return true
    }

    override fun suspendAppWithLease(packageName: String?, maxDurationMs: Long, clearOnBoot: Boolean): Boolean {
        if (packageName.isNullOrBlank() || !InputValidationUtils.isValidPackageName(packageName)) return false
        val uid = Binder.getCallingUid()
        if (BootCriticalPackages.refuse(TAG, "suspendAppWithLease", packageName, callingUserId())) return false
        return leases().take(uid, packageName, maxDurationMs, clearOnBoot)
    }

    override fun unsuspendAllByCaller(): Int = leases().releaseAll(Binder.getCallingUid())

    override fun getSuspendedAppsByCaller(): List<String> = leases().heldBy(Binder.getCallingUid())

    override fun setAppEnabled(packageName: String?, enabled: Boolean): Boolean {
        if (packageName.isNullOrBlank() || !InputValidationUtils.isValidPackageName(packageName)) return false
        val userId = callingUserId()
        if (!enabled && BootCriticalPackages.refuse(TAG, "setAppEnabled", packageName, userId)) return false
        return ShellExecutor.execBool("pm", if (enabled) "enable" else "disable-user", "--user", userId.toString(), packageName)
    }

    override fun isAppSuspended(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // Primary: ApplicationInfo.FLAG_SUSPENDED — direct Binder IPC, no text parsing
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            if (ai != null) return (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        } catch (e: Exception) {
            Log.w(TAG, "isAppSuspended IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        return ShellExecutor.exec("pm", "dump", packageName).lines().any { it.trim() == "suspended=true" }
    }

    override fun installApk(apkPath: String?): Boolean {
        if (apkPath.isNullOrBlank()) return false
        if (!InputValidationUtils.isSafePath(apkPath)) return false
        // No -g: it granted the installed app every runtime permission it requests, with no
        // prompt. A new app starts with none; an update keeps what the app already holds.
        // --user: without it pm installs for every user and profile.
        return ShellExecutor.execHeavy("pm", "install", "--user", callingUserId().toString(), apkPath) == 0
    }

    override fun isAppDebuggable(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // Primary: ApplicationInfo.FLAG_DEBUGGABLE — direct Binder IPC
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            if (ai != null) return (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        } catch (e: Exception) {
            Log.w(TAG, "isAppDebuggable IPC failed for $packageName, falling back", e)
        }
        // Fallback: run-as exits 0 only for debuggable apps
        return ShellExecutor.execBool("run-as", packageName, "true")
    }

    override fun isBackupAllowed(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        // Primary: ApplicationInfo.FLAG_ALLOW_BACKUP — direct Binder IPC
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            if (ai != null) return (ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        } catch (e: Exception) {
            Log.w(TAG, "isBackupAllowed IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        return ShellExecutor.exec("pm", "dump", packageName).lines().any { it.trim().equals("allowBackup=true", ignoreCase = true) }
    }

    override fun getAppDataDir(packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        // Primary: ApplicationInfo.dataDir — direct Binder IPC, no text parsing
        try {
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, callingUserId())
            val dir = ai?.dataDir
            if (!dir.isNullOrEmpty()) return dir
        } catch (e: Exception) {
            Log.w(TAG, "getAppDataDir IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump parse
        return ShellExecutor.exec("pm", "dump", packageName).lines()
            .firstOrNull { it.trim().startsWith("dataDir=") }
            ?.trim()?.removePrefix("dataDir=")?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
