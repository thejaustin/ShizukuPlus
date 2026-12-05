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

    /** The requested permissions whose flag says "granted"; empty when either array is missing. */
    fun grantedOf(requested: Array<String>?, flags: IntArray?): List<String> {
        if (requested == null || flags == null) return emptyList()
        return requested.filterIndexed { i, _ -> flags.getOrElse(i) { 0 } and REQUESTED_PERMISSION_GRANTED != 0 }
    }

    /** What [packageName] holds right now for [userId]; empty when it is not installed. */
    fun capture(packageName: String, userId: Int): List<String> = try {
        val info = Android17Compat.getPackageInfo(packageName, GET_PERMISSIONS, userId)
        grantedOf(info?.requestedPermissions, info?.requestedPermissionsFlags)
    } catch (e: Throwable) {
        Log.w(TAG, "could not read the granted permissions of $packageName", e)
        emptyList()
    }

    /**
     * Grants each of [permissions] to [packageName] again and returns how many the system took.
     * The snapshot also lists install-time permissions, which the install itself already gave
     * back; the system refuses to "grant" those, which is expected and not an error.
     */
    fun regrant(packageName: String, userId: Int, permissions: List<String>): Int {
        var count = 0
        for (permission in permissions) {
            try {
                Android17Compat.grantRuntimePermission(packageName, permission, userId)
                count++
            } catch (_: Throwable) {
                // Not a runtime permission, or no longer requested by the new build.
            }
        }
        return count
    }
}
