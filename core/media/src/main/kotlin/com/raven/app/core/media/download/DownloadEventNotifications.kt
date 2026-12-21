package com.raven.app.core.media.download

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.raven.app.core.media.R

/** Presentation of a completed or failed download. */
data class DownloadEventNotificationContent(
    val title: String,
    val body: String,
    val accentColor: Int?,
    val visibilitySecret: Boolean,
)

internal object DownloadEventNotifications {
    fun formatContent(
        isCompleted: Boolean,
        isVideo: Boolean,
        title: String,
        detail: String?,
        privacySensitive: Boolean,
    ): DownloadEventNotificationContent {
        if (privacySensitive) {
            return DownloadEventNotificationContent(
                title = if (isCompleted) "离线下载已完成" else "离线下载失败",
                body = if (isCompleted) "内容已保存到离线下载" else "下载失败，请打开应用查看详情",
                accentColor = null,
                visibilitySecret = true,
            )
        }
        val kind = if (isVideo) "视频" else "图集"
        val outcome = if (isCompleted) "完成" else "失败"
        val cleanTitle = title.ifBlank { "离线$kind" }
        return DownloadEventNotificationContent(
            title = "${kind}离线下载$outcome",
            body = if (!detail.isNullOrBlank()) "$cleanTitle · $detail" else cleanTitle,
            accentColor = DownloadNotifications.resolveNotificationAccentColor(false, isError = !isCompleted),
            visibilitySecret = false,
        )
    }

    fun stableId(downloadId: String): Int =
        DownloadNotice.resolve(sensitive = false, disguised = false, idHash = downloadId.hashCode()).eventId

    @SuppressLint("MissingPermission")
    fun post(
        context: Context?,
        downloadId: String,
        title: String,
        isVideo: Boolean,
        detail: String?,
        privacySensitive: Boolean,
        isCompleted: Boolean,
    ) {
        val appContext = context?.applicationContext ?: return
        withDownloadFallback("DownloadNotifications", "Unable to post a download result", Unit) {
            if (!canPostNotifications(appContext)) return@withDownloadFallback
            DownloadNotificationBuilder.ensureChannels(appContext)
            val notice = DownloadNotice.resolve(
                sensitive = privacySensitive,
                disguised = DownloadNotifications.isLauncherDisguised(appContext),
                idHash = downloadId.hashCode(),
            )
            val id = notice.eventId
            val content = formatContent(isCompleted, isVideo, title, detail, notice.redacted)
            val icon = if (isCompleted) R.drawable.ic_raven_notification_download_done else R.drawable.ic_raven_notification_error
            val builder = NotificationCompat.Builder(appContext, DownloadNotifications.CHANNEL_DOWNLOAD_EVENTS)
                .setSmallIcon(icon)
                .setContentTitle(content.title)
                .setContentText(content.body)
                .setContentIntent(DownloadNotificationBuilder.openDownloadsIntent(appContext, id))
                .setAutoCancel(true)
            content.accentColor?.let(builder::setColor)
            if (content.visibilitySecret) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            NotificationManagerCompat.from(appContext).notify(id, builder.build())
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}
