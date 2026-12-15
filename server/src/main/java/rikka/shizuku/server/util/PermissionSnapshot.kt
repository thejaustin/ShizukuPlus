package rikka.shizuku.server.util

import android.util.Log
import af.shizuku.common.compat.Android17Compat

/**
 * Carries an app's granted permissions across an uninstall-and-reinstall of the same app, so the
 * reinstall needs no blanket `pm install -g`: [capture] before the old build goes, [regrant]
 * once the new one is in. The app ends up with what the user had granted, never more.
 */
object PermissionSnapshot {
    private const val TAG = "PermissionSnapshot"

    // PackageManager.GET_PERMISSIONS and PackageInfo.REQUESTED_PERMISSION_GRANTED
    private const val GET_PERMISSIONS = 4096L
    private const val REQUESTED_PERMISSION_GRANTED = 2

    data class RegrantResult(
        val granted: Int,
        val failed: List<String>,
    ) {
        val ok: Boolean get() = failed.isEmpty()
    }

    /** The requested permissions whose flag says "granted"; empty when either array is missing. */
    fun grantedOf(requested: Array<String>?, flags: IntArray?): List<String> {
        if (requested == null || flags == null) return emptyList()
        return requested.filterIndexed { i, _ -> flags.getOrElse(i) { 0 } and REQUESTED_PERMISSION_GRANTED != 0 }
    }

    /**
     * Same as [grantedOf], but returns `null` when [requested] is non-empty and [flags] is missing
     * or shorter than [requested], so callers can distinguish a failed/truncated read from an app
     * with zero granted permissions.
     */
    fun grantedOfOrNull(requested: Array<String>?, flags: IntArray?): List<String>? {
        if (requested == null || requested.isEmpty()) return emptyList()
        if (flags == null || flags.size < requested.size) return null
        return requested.filterIndexed { i, _ -> flags[i] and REQUESTED_PERMISSION_GRANTED != 0 }
    }

    /**
     * What [packageName] holds right now for [userId], or `null` if the package info could not be
     * read (not installed, IPC returned null/threw, or permission flags were missing).
     */
    fun capture(packageName: String, userId: Int): List<String>? = try {
        val info = Android17Compat.getPackageInfo(packageName, GET_PERMISSIONS, userId)
        if (info == null) {
            Log.w(TAG, "could not read PackageInfo for $packageName (user $userId)")
            null
        } else {
            val granted = grantedOfOrNull(info.requestedPermissions, info.requestedPermissionsFlags)
            if (granted == null) {
                Log.w(TAG, "incomplete permission flags for $packageName (user $userId)")
            }
            granted
        }
    } catch (e: Throwable) {
        Log.w(TAG, "could not read the granted permissions of $packageName (user $userId)", e)
        null
    }

    /**
     * Grants each of [permissions] to [packageName] for [userId] again.
     *
     * The snapshot also lists install-time permissions, which the install itself already gave back;
     * when [Android17Compat.grantRuntimePermission] refuses a permission, we check the installed
     * package's current permissions: if already granted or no longer requested by the installed
     * build, it is skipped. Otherwise we fall back to `pm grant --user <userId>` and report any
     * permission that still failed in [RegrantResult.failed].
     */
    fun regrant(packageName: String, userId: Int, permissions: List<String>): RegrantResult {
        var count = 0
        val failed = mutableListOf<String>()
        var postInfoLoaded = false
        var postRequested: Set<String>? = null
        var postGranted: Set<String>? = null

        fun loadPostInfo() {
            if (postInfoLoaded) return
            postInfoLoaded = true
            val info = try {
                Android17Compat.getPackageInfo(packageName, GET_PERMISSIONS, userId)
            } catch (e: Throwable) {
                Log.w(TAG, "could not verify post-install permissions of $packageName (user $userId)", e)
                null
            }
            if (info != null) {
                val req = info.requestedPermissions
                val grantedNow = grantedOfOrNull(req, info.requestedPermissionsFlags)
                if (grantedNow != null) {
                    postRequested = req?.toSet().orEmpty()
                    postGranted = grantedNow.toSet()
                }
            }
        }

        for (permission in permissions) {
            try {
                Android17Compat.grantRuntimePermission(packageName, permission, userId)
                count++
            } catch (e: Throwable) {
                loadPostInfo()
                if (postGranted?.contains(permission) == true) {
                    // Already granted by the install (e.g. install-time permission).
                    continue
                }
                if (postRequested != null && !postRequested!!.contains(permission)) {
                    // No longer requested by the installed build.
                    continue
                }
                if (ShellExecutor.execCode("pm", "grant", "--user", userId.toString(), packageName, permission) == 0) {
                    count++
                } else {
                    Log.w(TAG, "failed to re-grant $permission to $packageName (user $userId)", e)
                    failed.add(permission)
                }
            }
        }
        return RegrantResult(count, failed)
    }
}
