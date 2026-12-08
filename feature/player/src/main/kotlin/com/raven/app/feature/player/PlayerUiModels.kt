package com.raven.app.feature.player

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import java.util.Locale

/**
 * Rendered tag with optional Chinese translation and subscription status.
 */
@Immutable
data class PlayerTagDisplay(
    val tag: TagRef,
    val displayLabel: String,
    val translatedLabel: String? = null,
    val isSubscribed: Boolean = false,
)

/**
 * Active sequential queue presentation for the currently playing video.
 */
@Immutable
data class PlayerQueueUiState(
    val token: String,
    val title: String,
    val currentIndex: Int,
    val totalCount: Int,
    val items: List<MediaItem>,
    val nextItem: MediaItem?,
    val remainingCount: Int,
    val offlineOnly: Boolean,
    val repeatMode: QueueRepeatMode = QueueRepeatMode.OFF,
    val shuffle: Boolean = false,
    val autoContinueEnabled: Boolean = false,
    val autoContinueCountdownActive: Boolean = false,
    val autoContinueRemainingMs: Long = 0L,
) {
    val hasNext: Boolean
        get() = repeatMode != QueueRepeatMode.ONE &&
            (nextItem != null || (shuffle && totalCount > 1))

    val autoContinueRemainingSeconds: Int
        get() = if (autoContinueCountdownActive) {
            ((autoContinueRemainingMs.coerceAtLeast(0L) + 999L) / 1_000L).toInt()
        } else {
            0
        }
}

/** Queue-level repeat policy: [ONE] replays the current video, [ALL] wraps at the queue end. */
enum class QueueRepeatMode(val label: String) {
    OFF("关闭"),
    ONE("单集循环"),
    ALL("队列循环"),
}

/** Session-level player screen orientation lock; [AUTO] follows the system/fullscreen policy. */
enum class PlayerOrientationLock(val label: String) {
    AUTO("自动"),
    PORTRAIT("竖屏"),
    LANDSCAPE("横屏");

    fun next(): PlayerOrientationLock = entries[(ordinal + 1) % entries.size]
}

/**
 * Active monotonic sleep timer countdown state (backed by `elapsedRealtime()`).
 */
@Immutable
data class PlayerSleepTimerState(
    val isActive: Boolean = false,
    val durationMinutes: Int = 0,
    val remainingMs: Long = 0L,
) {
    val formattedRemaining: String
        get() {
            if (!isActive || remainingMs <= 0L) return ""
            val totalSeconds = ((remainingMs + 999L) / 1_000L).toInt().coerceAtLeast(0)
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
}

/** Video aspect scaling modes supported by [VideoPlayerScreen]. */
enum class VideoResizeMode(val label: String, val fixedRatio: Float? = null) {
    FIT("自适应"),
    ZOOM("裁切充满"),
    FILL("拉伸"),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_4_3("4:3", 4f / 3f);

    fun next(): VideoResizeMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromName(name: String?): VideoResizeMode =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: FIT
    }
}
