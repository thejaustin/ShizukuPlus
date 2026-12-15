package rikka.shizuku.server.util

import android.os.IBinder
import java.util.function.BooleanSupplier

/**
 * Per-call check for the sub-binders. The getter already refuses to hand one out while its
 * feature or developer option is off or the app's API scope was removed, but an app that got
 * the binder earlier keeps it; checking each transaction makes the change take effect.
 */
object RiskyBinderGate {
    fun enforce(code: Int, allowed: BooleanSupplier, name: String) {
        if (code in IBinder.FIRST_CALL_TRANSACTION..IBinder.LAST_CALL_TRANSACTION && !allowed.asBoolean) {
            throw SecurityException("$name is turned off in Shizuku+, or this app's access to it was removed")
        }
    }
}
