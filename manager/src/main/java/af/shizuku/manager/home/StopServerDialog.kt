package af.shizuku.manager.home

import af.shizuku.manager.R
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.UserStopFlag
import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import rikka.shizuku.Shizuku

/** Asks before stopping the running server; the stop flag keeps the watchdog from restarting it. */
fun showStopServerDialog(context: Context) {
    if (!ShizukuStateMachine.isRunning()) return
    MaterialAlertDialogBuilder(context)
        .setMessage(R.string.dialog_stop_message)
        .setPositiveButton(android.R.string.ok) { _, _ ->
            ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPING)
            runCatching {
                UserStopFlag.mark()
                Shizuku.exit()
            }
        }.setNegativeButton(android.R.string.cancel, null)
        .show()
}
