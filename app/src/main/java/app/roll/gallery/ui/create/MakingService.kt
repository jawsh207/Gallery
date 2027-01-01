package app.roll.gallery.ui.create

import app.roll.gallery.intents.backToGallery
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.roll.gallery.R
import kotlin.math.roundToInt

/**
 * Keeps Gallery running while it makes or saves a video. Android freezes an app soon after it
 * leaves the screen, which would stop a long video part way; a foreground service with a
 * notification prevents that. It does nothing else: the work itself is run by the view model,
 * which starts this, updates the progress shown and stops it.
 */
class MakingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Refused when the day's allowance for this kind of work is used up; the video is then
        // only made while Gallery is open.
        runCatching { startForeground(ID, notification(this, 0f), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING) }
            .onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    /** Android's time limit for this kind of work; the app is stopped if the service isn't. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    /** Starting and stopping it, and its notification. */
    companion object {
        private const val CHANNEL = "making"
        private const val ID = 2
        private var shown = -1

        /** Starts it. Gallery has to be on the screen, which it is when a video is saved. */
        fun start(context: Context) {
            shown = -1
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.making_channel), NotificationManager.IMPORTANCE_LOW),
            )
            // Not startForegroundService: that crashes the app if it's stopped before it gets going.
            runCatching { context.startService(Intent(context, MakingService::class.java)) }
        }

        /** Shows [progress], 0 to 1, in the notification. Only whole percents are sent on. */
        fun update(context: Context, progress: Float) {
            val percent = (progress * 100).roundToInt()
            if (percent == shown) return
            shown = percent
            context.getSystemService(NotificationManager::class.java).let { manager ->
                // Only while it's up, so a late update can't leave one behind.
                if (manager.activeNotifications.any { it.id == ID }) manager.notify(ID, notification(context, progress))
            }
        }

        /** Stops it and takes the notification away. */
        fun stop(context: Context) {
            context.stopService(Intent(context, MakingService::class.java))
        }

        private fun notification(context: Context, progress: Float): Notification =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.making))
                .setProgress(100, (progress * 100).roundToInt(), false)
                .setContentIntent(backToGallery(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
    }
}
