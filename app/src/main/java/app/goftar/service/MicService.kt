package app.goftar.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.goftar.GoftarApp
import app.goftar.R
import app.goftar.ui.MainActivity

/**
 * Foreground service of type "microphone" that lets the bubble record while another app is in front.
 *
 * Android 14+ rule: a microphone FGS may only be CREATED while Goftar is visible (an activity in front) or from one of
 * the listed exemptions, such as the user tapping Goftar's notification. So it is started from the app (onboarding,
 * Home) or from the "آماده‌سازی" action of [notifyNeedsStandby], and then stays up in "standby" while the
 * accessibility service runs. Recording itself happens in-process while this service exists.
 */
class MicService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            running = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this), type)
            running = true
            getSystemService(NotificationManager::class.java).cancel(NEEDS_STANDBY_ID)
        } catch (t: Throwable) {
            // ForegroundServiceStartNotAllowedException / SecurityException: started from the background.
            Log.w(TAG, "cannot enter foreground: $t")
            running = false
            notifyNeedsStandby(this)
            stopSelf()
        }
        // Not sticky: a restart by the system would come from the background and be refused on Android 14+.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val TAG = "GoftarMic"
        private const val NOTIFICATION_ID = 11
        private const val NEEDS_STANDBY_ID = 12
        const val ACTION_STANDBY = "app.goftar.STANDBY"
        const val ACTION_STOP = "app.goftar.STOP"

        @Volatile var running = false
            private set

        /** Call while an activity of Goftar is visible, or from a notification action. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, MicService::class.java).setAction(ACTION_STANDBY))
            } catch (t: Throwable) {
                Log.w(TAG, "start refused: $t")
                notifyNeedsStandby(context)
            }
        }

        fun stop(context: Context) {
            if (running) context.startService(Intent(context, MicService::class.java).setAction(ACTION_STOP))
        }

        private fun buildNotification(context: Context): Notification {
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(context, 1, Intent(context, MicService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(context, GoftarApp.CHANNEL_MIC)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(context.getString(R.string.notif_standby_title))
                .setContentText(context.getString(R.string.notif_standby_text))
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.notif_stop), stop)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        /** A tap on this notification's action starts the service; that tap is an allowed way to start it. */
        fun notifyNeedsStandby(context: Context) {
            val start = PendingIntent.getForegroundService(context, 2, Intent(context, MicService::class.java).setAction(ACTION_STANDBY), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, GoftarApp.CHANNEL_MIC)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(context.getString(R.string.notif_needs_title))
                .setContentText(context.getString(R.string.notif_needs_text))
                .setContentIntent(start)
                .addAction(0, context.getString(R.string.notif_needs_action), start)
                .setAutoCancel(true)
                .build()
            try { context.getSystemService(NotificationManager::class.java).notify(NEEDS_STANDBY_ID, n) } catch (_: SecurityException) {}
        }
    }
}
