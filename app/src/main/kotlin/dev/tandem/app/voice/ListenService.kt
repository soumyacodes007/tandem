package dev.tandem.app.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import dev.tandem.app.MainActivity
import dev.tandem.app.R
import dev.tandem.app.TandemApp

/**
 * Keeps the microphone usable while you are in other apps. Android only lets an app listen in
 * the background from a foreground service that was started while the app was in front.
 */
class ListenService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as TandemApp).runtime.stopListening()
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            START_NOT_STICKY
        } catch (e: RuntimeException) {
            // Started from the background: Android refuses microphone access.
            (application as TandemApp).runtime.onListenServiceRefused()
            stopSelf()
            START_NOT_STICKY
        }
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Listening", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ListenService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Tandem is listening")
            .setContentText("Say what you want done, or “stop”.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop listening", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "listening"
        private const val ACTION_STOP = "dev.tandem.app.STOP_LISTENING"

        /** False when Android does not allow starting it right now (app in the background). */
        fun start(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, ListenService::class.java))
            true
        } catch (e: RuntimeException) {
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListenService::class.java))
        }
    }
}
