package af.shizuku.manager.receiver

import af.shizuku.manager.BuildConfig
import android.content.Context
import android.content.Intent

class ManualStartReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(
        context: Context,
        intent: Intent,
    ) {
        // The stock action is accepted too, so clients built for Shizuku can drive this package.
        val action = intent.action
        if (action != "${BuildConfig.APPLICATION_ID}.START" && action != "moe.shizuku.privileged.api.START") return

        // Token-authenticated, so this is an explicit start: it may raise one new dialog even if
        // a previous one went unanswered.
        af.shizuku.manager.adb.AdbAuthWait
            .clearUnanswered()
        ShizukuReceiverStarter.start(context)
    }
}
