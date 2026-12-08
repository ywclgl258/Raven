package com.raven.app

import androidx.compose.runtime.Immutable
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.SiteId

/** 悬浮播放球所需的最小播放快照：仅保留播放态与跳转详情所需字段。 */
@Immutable
internal data class AudioMiniBarPresentation(
    val siteId: SiteId,
    val mediaId: String,
    val workUrl: String,
    val title: String,
    val coverUrl: String,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val queueToken: String?,
)

internal fun AudioPlaybackState.toMiniBarPresentation() = AudioMiniBarPresentation(
    siteId = siteId,
    mediaId = mediaId,
    workUrl = workUrl,
    title = title,
    coverUrl = coverUrl,
    isPlaying = isPlaying,
    isBuffering = isBuffering,
    queueToken = queueToken,
)
