package rikka.shizuku.server

import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Process
import af.shizuku.common.compat.Android17Compat
import rikka.hidden.compat.PackageManagerApis
import rikka.shizuku.server.util.ShellExecutor
import java.io.File

/**
 * Suspends apps with the pm command. setPackagesSuspendedAsUser has had five argument lists since
 * Android 7 while this command stayed the same.
 */
internal object PackageSuspender {
    fun set(
        packageName: String,
        userId: Int,
        suspended: Boolean,
    ): Boolean {
        ShellExecutor.exec("pm", if (suspended) "suspend" else "unsuspend", "--user", userId.toString(), packageName)
        // pm exits with 0 even when Android refuses (the launcher, the dialer, an admin app).
        return isSuspended(packageName, userId) == suspended
    }

    /** Null when the app isn't there. */
    fun isSuspended(
        packageName: String,
        userId: Int,
    ): Boolean? = Android17Compat.getApplicationInfo(packageName, 0L, userId)?.let { it.flags and ApplicationInfo.FLAG_SUSPENDED != 0 }
}

/** The phone, as [SuspensionLeases] sees it. */
internal class LeaseSystem(
    private val handler: Handler,
    private val check: Runnable,
) : SuspensionLeases.System {
    private val boot by lazy { File("/proc/sys/kernel/random/boot_id").readText().trim() }

    override fun now() = System.currentTimeMillis()

    override fun bootId() = boot

    override fun setSuspended(
        packageName: String,
        userId: Int,
        suspended: Boolean,
    ) = PackageSuspender.set(packageName, userId, suspended)

    override fun isSuspended(
        packageName: String,
        userId: Int,
    ) = PackageSuspender.isSuspended(packageName, userId) == true

    override fun isInstalled(
        packageName: String,
        userId: Int,
    ) = PackageSuspender.isSuspended(packageName, userId) != null

    // A failed lookup must not look like an uninstall.
    override fun uidExists(uid: Int) =
        uid < Process.FIRST_APPLICATION_UID || runCatching { !PackageManagerApis.getPackagesForUid(uid).isNullOrEmpty() }.getOrDefault(true)

    override fun schedule(delayMs: Long) {
        handler.removeCallbacks(check)
        handler.postDelayed(check, delayMs)
    }
}
