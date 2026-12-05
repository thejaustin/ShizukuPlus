package af.shizuku.manager.utils

import android.content.Context
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.receiver.ShizukuReceiverStarter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Replaces a server left running by a pre-update build: stops it, then starts one on the current
 * build as soon as it is gone. The stop is not the user's, so it clears the stop flag the Watchdog
 * honours, and a start that never comes (the server ignoring exit()) just leaves the Restart
 * choice to the next launch.
 */
object StaleServerRestarter {
    private val inFlight = AtomicBoolean(false)

    fun restart(context: Context) {
        if (!inFlight.compareAndSet(false, true)) return
        val app = context.applicationContext
        lateinit var listener: (ShizukuStateMachine.State) -> Unit
        listener = { state ->
            if (state == ShizukuStateMachine.State.STOPPED || state == ShizukuStateMachine.State.CRASHED) {
                ShizukuStateMachine.removeListener(listener)
                UserStopFlag.clear()
                inFlight.set(false)
                ShizukuReceiverStarter.start(app, true)
            }
        }
        ShizukuStateMachine.addListener(listener)
        ShizukuReceiverStarter.stop()
    }

    /**
     * For the "Restart after an update" setting: runs when the binder arrives, so the stale server
     * is replaced in the background and not only once Home is opened. A server that refuses this
     * app as its manager ignores exit(), so it is left to Home's message.
     */
    fun restartIfStaleAndOptedIn(context: Context) {
        if (!ShizukuSettings.isAutoRestartAfterUpdateEnabled()) return
        if (ShizukuStateMachine.serverRejectsManager) return
        if (!ShizukuStateMachine.isServerVersionSkewed()) return
        restart(context)
    }
}
