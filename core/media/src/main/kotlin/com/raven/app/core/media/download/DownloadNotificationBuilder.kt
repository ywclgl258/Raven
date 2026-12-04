package com.raven.app.core.media.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.raven.app.core.media.R

/** Rendering inputs for a download foreground service notification. */
data class OngoingDownloadNotificationRequest(
    val channelId: String,
    val title: String,
    val contentText: String,
    val contentIntent: PendingIntent?,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val privacySensitive: Boolean,
    val pausePendingIntent: PendingIntent? = null,
    val pauseActionLabel: String = DownloadNotifications.LABEL_PAUSE_ACTION,
    @DrawableRes val smallIconRes: Int = R.drawable.ic_raven_notification_download,
)

internal object DownloadNotificationBuilder {
    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val progressChannels = mapOf(
            DownloadNotifications.CHANNEL_VIDEO_PROGRESS to R.string.raven_video_download_channel,
            DownloadNotifications.CHANNEL_GALLERY_PROGRESS to R.string.raven_gallery_download_channel,
        )
        for ((id, titleRes) in progressChannels) {
            val channel = NotificationChannel(id, context.getString(titleRes), NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            manager.createNotificationChannel(channel)
        }
        manager.createNotificationChannel(
            NotificationChannel(
                DownloadNotifications.CHANNEL_DOWNLOAD_EVENTS,
                context.getString(R.string.raven_download_events_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    fun openDownloadsIntent(context: Context, requestCode: Int): PendingIntent? {
        val intent = Intent(Intent.ACTION_MAIN)
            .setClassName(context.packageName, "com.raven.app.MainActivity")
            .putExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun pauseIntent(context: Context, serviceClass: Class<out Service>, action: String, requestCode: Int): PendingIntent? {
        if (action.isBlank()) return null
        val intent = Intent(context, serviceClass).setAction(action)
        return PendingIntent.getService(
            context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun ongoing(context: Context, request: OngoingDownloadNotificationRequest): Notification {
        val sensitive = request.privacySensitive || DownloadNotifications.isLauncherDisguised(context)
        val spec = DownloadNotifications.resolveProgressNotificationSpec(
            sdkInt = Build.VERSION.SDK_INT,
            progress = request.progress,
            max = request.max,
            indeterminate = request.indeterminate,
            privacySensitive = sensitive,
            allowPauseAction = request.pausePendingIntent != null,
        )
        if (spec.useProgressStyle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            return ongoingApi36(context, request, spec)
        }
        val builder = NotificationCompat.Builder(context, request.channelId)
            .setSmallIcon(request.smallIconRes)
            .setContentTitle(request.title)
            .setContentText(request.contentText)
            .setContentIntent(request.contentIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(spec.max, spec.progress, spec.indeterminate)
        spec.accentColor?.let(builder::setColor)
        if (sensitive) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        if (spec.showPauseAction && request.pausePendingIntent != null) {
            builder.addAction(android.R.drawable.ic_media_pause, request.pauseActionLabel, request.pausePendingIntent)
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun ongoingApi36(
        context: Context,
        request: OngoingDownloadNotificationRequest,
        spec: DownloadProgressNotificationSpec,
    ): Notification {
        val progressStyle = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressIndeterminate(false)
            .setProgress(spec.progress)
            .setProgressSegments(
                spec.segments.map { Notification.ProgressStyle.Segment(it.length).setColor(it.color) },
            )
        val builder = Notification.Builder(context, request.channelId)
            .setSmallIcon(request.smallIconRes)
            .setContentTitle(request.title)
            .setContentText(request.contentText)
            .setContentIntent(request.contentIntent)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setStyle(progressStyle)
        spec.accentColor?.let(builder::setColor)
        if (spec.showPauseAction && request.pausePendingIntent != null) {
            val pauseAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_media_pause),
                request.pauseActionLabel,
                request.pausePendingIntent,
            ).build()
            builder.addAction(pauseAction)
        }
        return builder.build()
    }
}
