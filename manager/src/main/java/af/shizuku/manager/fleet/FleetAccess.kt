package af.shizuku.manager.fleet

import af.shizuku.manager.utils.HeadlessLogger
import android.content.Context
import java.io.File
import java.io.IOException

/** Local consent. A backup, settings import or fleet profile cannot create this marker. */
object FleetAccess {
    const val RESULT_DISABLED = 5

    private fun marker(context: Context) = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, "fleet-access-enabled")

    fun isEnabled(context: Context): Boolean = marker(context).isFile

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ): Boolean {
        val file = marker(context)
        return try {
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
        }
    }
}
