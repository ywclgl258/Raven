package com.raven.app.core.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException

/**
 * onStartCommand cannot tell whether the OS requires foreground promotion. On Android O+
 * stopping first can crash the process even if the service never began work. Satisfy the
 * contract without opening a media session or revealing the item, then drop this command.
 */
internal fun Service.finishBlockedStart(
    startId: Int,
    notificationId: Int,
    channelId: String,
    @StringRes channelName: Int,
    @DrawableRes icon: Int,
): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(channelId, getString(channelName), NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            manager.createNotificationChannel(channel)
        }
        val notice = Notification.Builder(this, channelId)
            .setSmallIcon(icon)
            .setContentTitle(getString(R.string.raven_media_waiting))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED)
                }
            }
            .build()
        try {
            startForeground(notificationId, notice)
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (denied: IllegalStateException) {
            // A background startService call may lack foreground promotion privileges.
            RavenLog.w("StartupService", "Foreground promotion denied while waiting for storage", denied)
        }
    }
    stopSelfResult(startId)
    return Service.START_NOT_STICKY
}
