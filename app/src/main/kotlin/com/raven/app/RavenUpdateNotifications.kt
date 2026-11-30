package com.raven.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.raven.app.core.media.download.DownloadNotifications

internal object RavenUpdateNotifications {
    const val ACTION_OPEN_INBOX = "com.raven.app.action.OPEN_UPDATE_INBOX"
    private const val CHANNEL_ID = "raven-updates"
    private const val NOTIFICATION_ID = 911

    @SuppressLint("MissingPermission")
    fun post(context: Context, unreadCount: Int, redact: Boolean) {
        if (unreadCount <= 0) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.update_notifications_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { setShowBadge(false) },
            )
        }

        val openInbox = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_INBOX)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openInbox,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val effectiveRedact = DownloadNotifications.isEffectiveNotificationPrivacySensitive(
            privacySensitive = redact,
            launcherDisguised = DownloadNotifications.isLauncherDisguised(context),
        )
        val title = context.getString(R.string.update_notification_title)
        val genericText = context.getString(R.string.update_notification_redacted)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_raven_notification_update)
            .setContentTitle(title)
            .setContentText(genericText)
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_raven_notification_update)
            .setContentTitle(title)
            .setContentText(
                if (effectiveRedact) {
                    genericText
                } else {
                    context.getString(R.string.update_notification_unread, unreadCount)
                },
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
        DownloadNotifications.resolveNotificationAccentColor(privacySensitive = effectiveRedact)?.let(builder::setColor)
        manager.notify(NOTIFICATION_ID, builder.build())
    }
}
