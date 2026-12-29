package af.shizuku.manager.utils

import android.os.IBinder
import android.os.Parcel
import rikka.shizuku.server.ServerConstants
import timber.log.Timber

/**
 * Which build the running server says it is (#729). What the app remembers about starting it can be
 * wrong: ADB, a script or another start path can replace the server without the app knowing.
 */
sealed interface ServerBuild {
    /** The server reported [versionCode]. */
    data class Known(
        val versionCode: Int,
    ) : ServerBuild

    /** The server doesn't have the query, so it is older than the build that added it, or foreign. */
    data object Unsupported : ServerBuild

    /** Not asked yet, or the call failed. Says nothing about the server's age. */
    data object Unknown : ServerBuild

    /** Worth offering a restart to the user. */
    fun isOlderThan(installed: Int): Boolean =
        when (this) {
            is Known -> versionCode in 1 until installed
            Unsupported -> true
            Unknown -> false
        }

    /** Safe to restart without asking: only when the server itself reported an older build. */
    fun mayRestartUnasked(installed: Int): Boolean = this is Known && isOlderThan(installed)

    companion object {
        private const val DESCRIPTOR = "moe.shizuku.server.IShizukuService"

        /** Asks the server behind [binder]. A binder call: keep it off the main thread. */
        fun query(binder: IBinder): ServerBuild {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR)
                if (binder.transact(ServerConstants.BINDER_TRANSACTION_getServerBuild, data, reply, 0)) {
                    reply.readException()
                    val build = reply.readInt()
                    if (build > 0) Known(build) else Unknown
                } else {
                    Unsupported
                }
            } catch (e: Exception) {
                Timber.tag("ServerBuild").w(e, "Couldn't read the server's build")
                Unknown
            } finally {
                reply.recycle()
                data.recycle()
            }
        }
    }
}
