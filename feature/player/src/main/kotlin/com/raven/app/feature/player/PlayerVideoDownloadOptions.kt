package com.raven.app.feature.player

import com.raven.app.core.media.download.preferredVideoDownloadOption
import com.raven.app.core.media.download.videoDownloadOptions
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream

internal fun playerVideoDownloadOptions(detail: VideoDetail?, onlineStreams: List<VideoStream>): List<VideoStream> =
    videoDownloadOptions(onlineStreams.ifEmpty { detail?.streams.orEmpty() } + detail?.downloadStreams.orEmpty())

internal fun preferredPlayerVideoDownloadOption(
    item: MediaItem,
    session: PlayerSessionState,
    playback: PlayerPlaybackPort,
): VideoStream? {
    val onlineStreams = playback.state.value.takeIf {
        !it.isOffline && it.siteId == item.siteId && it.mediaId == item.id
    }?.availableStreams.orEmpty()
    val detail = session.localState.value.ui.detail?.takeIf {
        it.item.siteId == item.siteId && it.item.id == item.id
    }
    return preferredVideoDownloadOption(
        playerVideoDownloadOptions(detail, onlineStreams),
        session.effectivePlaybackPrefs.value.preferredQuality,
    )
}
