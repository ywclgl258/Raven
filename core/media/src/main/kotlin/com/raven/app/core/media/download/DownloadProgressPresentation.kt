package com.raven.app.core.media.download

import java.util.Locale
import kotlin.math.roundToInt

/** A positive-length segment of the Android 16 progress bar. */
data class ProgressSegmentSpec(val length: Int, val color: Int)

/** Rendering decisions for an ongoing download notification across API levels. */
data class DownloadProgressNotificationSpec(
    val useProgressStyle: Boolean,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val accentColor: Int?,
    val segments: List<ProgressSegmentSpec>,
    val showPauseAction: Boolean,
)

internal object DownloadProgressPresentation {
    fun segments(
        progress: Int,
        max: Int,
        completedColor: Int = DownloadNotifications.BRAND_ACCENT_COLOR,
        remainingColor: Int = DownloadNotifications.PROGRESS_REMAINING_SEGMENT_COLOR,
    ): List<ProgressSegmentSpec> {
        if (max <= 0) return emptyList()
        val clamped = progress.coerceIn(0, max)
        val remaining = max - clamped
        return buildList(2) {
            if (clamped > 0) add(ProgressSegmentSpec(length = clamped, color = completedColor))
            if (remaining > 0) add(ProgressSegmentSpec(length = remaining, color = remainingColor))
        }
    }

    fun resolve(
        sdkInt: Int,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
        privacySensitive: Boolean,
        allowPauseAction: Boolean = true,
    ): DownloadProgressNotificationSpec {
        val effectiveIndeterminate = privacySensitive || indeterminate || max <= 0
        val normalizedMax = if (effectiveIndeterminate) 0 else max.coerceAtLeast(1)
        val normalizedProgress = if (effectiveIndeterminate) 0 else progress.coerceIn(0, normalizedMax)
        val useProgressStyle = sdkInt >= DownloadNotifications.ANDROID_16_API_LEVEL && !effectiveIndeterminate
        return DownloadProgressNotificationSpec(
            useProgressStyle = useProgressStyle,
            progress = normalizedProgress,
            max = normalizedMax,
            indeterminate = effectiveIndeterminate,
            accentColor = DownloadNotifications.resolveNotificationAccentColor(privacySensitive),
            segments = if (useProgressStyle) {
                segments(progress = normalizedProgress, max = normalizedMax)
            } else {
                emptyList()
            },
            showPauseAction = allowPauseAction,
        )
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1_024L) return "$safe B"
        return when {
            safe < 1_024L * 1_024L -> String.format(Locale.ROOT, "%.1f KB", safe / 1_024.0)
            safe < 1_024L * 1_024L * 1_024L -> String.format(Locale.ROOT, "%.1f MB", safe / (1_024.0 * 1_024.0))
            else -> String.format(Locale.ROOT, "%.2f GB", safe / (1_024.0 * 1_024.0 * 1_024.0))
        }
    }

    fun videoFraction(
        percentDownloaded: Float,
        bytesDownloaded: Long,
        contentLength: Long,
        isCompleted: Boolean,
        fallback: Float = 0f,
    ): Float {
        if (isCompleted) return 1f
        if (percentDownloaded >= 0f && percentDownloaded.isFinite()) {
            return (percentDownloaded / 100f).coerceIn(0f, 1f)
        }
        if (contentLength > 0L && bytesDownloaded > 0L) {
            return (bytesDownloaded.toFloat() / contentLength.toFloat()).coerceIn(0f, 0.99f)
        }
        return fallback.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    }

    fun videoText(
        title: String,
        percentDownloaded: Float,
        bytesDownloaded: Long,
        contentLength: Long,
        waitingForNetwork: Boolean,
    ): String {
        val cleanTitle = title.ifBlank { "视频任务" }
        if (waitingForNetwork) return "等待网络条件 · $cleanTitle"
        val safeBytes = bytesDownloaded.coerceAtLeast(0L)
        val computedPercent = when {
            percentDownloaded >= 0f && percentDownloaded.isFinite() -> percentDownloaded.roundToInt().coerceIn(0, 100)
            contentLength > 0L && safeBytes > 0L ->
                ((safeBytes.toDouble() / contentLength.toDouble()) * 100.0).roundToInt().coerceIn(0, 99)
            else -> -1
        }
        val downloaded = formatBytes(safeBytes)
        if (computedPercent >= 0) {
            val size = if (contentLength > 0L) "$downloaded / ${formatBytes(contentLength)}" else "已下载 $downloaded"
            return "$cleanTitle · $computedPercent% · $size"
        }
        return if (safeBytes > 0L) "$cleanTitle · 已下载 $downloaded" else "$cleanTitle · 正在连接…"
    }

    fun galleryText(
        title: String,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        storageError: String?,
    ): String {
        if (!storageError.isNullOrBlank()) return "存储写入失败：$storageError"
        val cleanTitle = title.ifBlank { "图集任务" }
        val safeTotal = totalUnits.coerceAtLeast(0)
        val safeDone = completedUnits.coerceAtLeast(0)
        val base = if (safeTotal > 0) {
            val percent = ((safeDone.toFloat() / safeTotal.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            "$cleanTitle · $safeDone / $safeTotal 页 ($percent%)"
        } else {
            "$cleanTitle · 正在准备页面"
        }
        return if (downloadedBytes > 0L) "$base · ${formatBytes(downloadedBytes)}" else base
    }
}
