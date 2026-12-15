package af.shizuku.manager.receiver

import af.shizuku.manager.BuildConfig
import android.content.Context
import android.content.Intent

class ManualStopReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(
        context: Context,
        intent: Intent,
    ) {
        // The stock action is accepted too, so clients built for Shizuku can drive this package.
        val action = intent.action
        if (action != "${BuildConfig.APPLICATION_ID}.STOP" && action != "moe.shizuku.privileged.api.STOP") return

        ShizukuReceiverStarter.stop()
    }
}
