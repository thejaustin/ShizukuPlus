package af.shizuku.manager.fleet

import af.shizuku.manager.utils.HeadlessLogger
import android.content.Context
import java.io.File
import java.io.IOException

/** Local consent. A backup, settings import or fleet profile cannot create this marker. */
object FleetAccess {
    const val RESULT_DISABLED = 5

    private fun marker(context: Context): File? {
        val directory = context.createDeviceProtectedStorageContext()?.noBackupFilesDir ?: return null
        if (!directory.isAbsolute || !directory.isDirectory) return null
        return File(directory, "fleet-access-enabled")
    }

    fun isEnabled(context: Context): Boolean =
        try {
            marker(context)?.isFile == true
        } catch (_: RuntimeException) {
            // Diagnostics and background startup must still work when private storage is unavailable.
            false
        }

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ): Boolean {
        return try {
            val file = marker(context) ?: return false
            if (enabled) {
                file.createNewFile()
                if (!file.isFile) return false
                HeadlessLogger.init(context)
            } else {
                if (!file.delete() && file.exists()) return false
                HeadlessLogger.stop()
            }
            true
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }
}
