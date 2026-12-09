package com.raven.app.feature.player

import androidx.compose.runtime.Immutable
import com.raven.app.core.common.formatSpeedValue
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.media.playback.MediaTrackOption
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import kotlin.math.abs

/** Complete reactive UI state for [VideoPlayerScreen]. */
@Immutable
data class PlayerUiState(
    val launchArgs: PlayerLaunchArgs? = null,
    val siteId: SiteId? = null,
    val siteDisplayName: String = "",
    val mediaId: String = "",
    val url: String = "",
    val title: String = "",
    val coverUrl: String = "",
    val isLoadingDetail: Boolean = false,
    val detail: VideoDetail? = null,
    val loadError: String? = null,
    val isLocalVideoMissing: Boolean = false,
    val requiresAuth: Boolean = false,
    val challengeRequired: Boolean = false,
    val supportsChallengeVerification: Boolean = false,
    // Engine playback snapshot
    val isInitialized: Boolean = false,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isVideoFrameReady: Boolean = false,
    val videoRecoveryGeneration: Long = 0L,
    val currentStream: VideoStream? = null,
    val availableStreams: List<VideoStream> = emptyList(),
    val isOffline: Boolean = false,
    val isLocal: Boolean = false,
    val hasSeekPreview: Boolean = false,
    val playbackError: String? = null,
    val isRefreshingExpiredStream: Boolean = false,
    val hasRefreshedExpiredStream: Boolean = false,
    val autoDowngradeCount: Int = 0,
    // Speed & preferences
    val playbackPreferences: PlaybackPreferences = PlaybackPreferences(),
    val sessionUserSpeed: Float? = null,
    val effectivePlaybackSpeed: Float = 1.0f,
    val isTemporarySpeedActive: Boolean = false,
    val isTemporarySpeedLocked: Boolean = false,
    val temporarySpeedValue: Float = 2.0f,
    val translateTags: Boolean = true,
    val reduceTransparency: Boolean = false,
    val backgroundAudioPlayback: Boolean = false,
    val subtitleFontScale: Float = AppSettings.DEFAULT_SUBTITLE_FONT_SCALE,
    val subtitleBottomMarginFraction: Float = AppSettings.DEFAULT_SUBTITLE_BOTTOM_MARGIN_FRACTION,
    val subtitleStrokeAlpha: Float = AppSettings.DEFAULT_SUBTITLE_STROKE_ALPHA,
    val defaultResizeMode: String = AppSettings.DEFAULT_RESIZE_MODE,
    val volumeBoostPercent: Int = AppSettings.DEFAULT_VOLUME_BOOST_PERCENT,
    val activeSkipRule: SeriesSkipRule? = null,
    val activeSkipSeriesKey: String = "",
    val activeSkipPrompt: ActiveSkipPrompt? = null,
    // Tracks, custom shelves & LAN cast
    val audioTracks: List<MediaTrackOption> = emptyList(),
    val subtitleTracks: List<MediaTrackOption> = emptyList(),
    val subtitlesEnabled: Boolean = false,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val castDevices: List<LanCastDevice> = emptyList(),
    val isScanningCast: Boolean = false,
    val activeCastDevice: LanCastDevice? = null,
    val castIsPlaying: Boolean = false,
    val castVolumePercent: Int = 100,
    // Controls, loop, sleep timer & lock
    val loopRange: VideoLoopRange = VideoLoopRange.NONE,
    val sleepTimer: PlayerSleepTimerState = PlayerSleepTimerState(),
    val isLocked: Boolean = false,
    val isFullscreen: Boolean = false,
    val orientationLock: PlayerOrientationLock = PlayerOrientationLock.AUTO,
    val showDiagnosticsHud: Boolean = false,
    val resumedFromMs: Long? = null,
    val noticeMessage: String? = null,
    // Personal library & social metadata
    val inWatchLater: Boolean = false,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val downloadStatus: DownloadStatus? = null,
    val downloadProgress: Float = 0f,
    val isOfflineDownloaded: Boolean = false,
    val authors: List<AuthorRef> = emptyList(),
    val tags: List<PlayerTagDisplay> = emptyList(),
    val characters: List<PlayerTagDisplay> = emptyList(),
    val categories: List<PlayerTagDisplay> = emptyList(),
    val comments: List<CommentItem> = emptyList(),
    val timeBookmarks: List<TimeBookmark> = emptyList(),
    val relatedItems: List<MediaItem> = emptyList(),
    val externalPlayers: List<ExternalPlayerLink> = emptyList(),
    val queue: PlayerQueueUiState? = null,
    val canLoadExternalSubtitle: Boolean = false,
    val externalSubtitleLabel: String? = null,
    val externalSubtitleSelected: Boolean = false,
) {
    val activeQualityLabel: String
        get() = when {
            isLocal -> "本地"
            isOffline -> currentStream?.label?.takeIf { it.isNotBlank() }?.let { "离线 · $it" } ?: "离线"
            else -> currentStream?.label?.takeIf { it.isNotBlank() }
                ?: currentStream?.quality?.takeIf { it.isNotBlank() }
                ?: "自动"
        }

    val effectiveDurationMs: Long
        get() = durationMs.takeIf { it > 0L }
            ?: detail?.item?.durationSeconds?.takeIf { it > 0 }?.let { it * 1_000L }
            ?: 0L

    val showQueueNextOverlay: Boolean
        get() = isEnded && queue?.hasNext == true

    val activeSpeedLabel: String
        get() = formatSpeedLabel(if (isTemporarySpeedActive) temporarySpeedValue else effectivePlaybackSpeed)

    val canChooseQuality: Boolean
        get() = !isOffline && !isLocal && availableStreams.size > 1

    val existingBookmarkGroups: List<String>
        get() = timeBookmarks.mapNotNull { it.groupName.trim().takeIf(String::isNotEmpty) }.distinct()
}

/** Formats playback speeds deterministically without locale decimal commas (`1.0×`, `1.25×`, `2.0×`). */
fun formatSpeedLabel(speed: Float): String {
    val safe = if (speed.isFinite() && speed > 0f) speed else 1.0f
    return formatSpeedValue(safe, minFractionDigits = 1, maxFractionDigits = 2)
}

/** Rounds slider floats cleanly to [step] increments (e.g., `0.25f` for playback speed). */
fun snapFloatToStep(value: Float, step: Float, min: Float, max: Float): Float {
    if (!value.isFinite() || step <= 0f) return min
    val steps = ((value - min) / step + 0.5f).toInt()
    val snapped = (min + steps * step).coerceIn(min, max)
    return if (abs(snapped - min) < 0.001f) min else snapped
}
