package af.shizuku.manager.dhizuku

import af.shizuku.manager.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import timber.log.Timber

/**
 * Foreground while a Dhizuku app has code running through us. Without it Android may freeze the
 * cached processes under the client's calls. It also tells the user that code is running.
 * Device and profile owners may start it from the background.
 */
class DhizukuCodeKeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        try {
            startForeground(NOTIFICATION_ID, notification())
        } catch (e: Exception) {
            Timber.w(e, "Dhizuku keep-alive could not go to the foreground")
        }
        if (!wanted) stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.dhizuku_code_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        return NotificationCompat
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_icon)
            .setContentTitle(getString(R.string.dhizuku_code_notification))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "dhizuku_code"
        private const val NOTIFICATION_ID = 0x44485a

        @Volatile private var wanted = false

        @Volatile private var instance: DhizukuCodeKeepAlive? = null

        fun set(
            context: Context,
            running: Boolean,
        ) {
            if (running == wanted) return
            wanted = running
            if (!running) {
                // Never stopService() here: stopping before startForeground() has run crashes.
                instance?.stopSelf()
                return
            }
            val intent = Intent(context, DhizukuCodeKeepAlive::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Timber.w(e, "Dhizuku keep-alive not started")
                wanted = false
            }
        }
    }
}
