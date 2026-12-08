package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

internal fun AudioWorkViewModel.openLyrics() = contentState.update { it.copy(lyricsOpen = true) }
internal fun AudioWorkViewModel.closeLyrics() = contentState.update { it.copy(lyricsOpen = false) }

/** Reorders the active work's playback queue without dropping the current track or position. */
internal fun AudioWorkViewModel.movePlaybackTrack(from: Int, to: Int) {
    val state = uiState.value
    val streams = state.playbackStreams
    if (from !in streams.indices || to !in streams.indices || from == to) return
    val updated = streams.toMutableList().apply { add(to, removeAt(from)) }
    val current = state.playback?.currentTrackIndex ?: -1
    applyEditedTracks(updated, remapAudioIndexAfterMove(current, from, to), resetPosition = false)
}

/** Removes a track from the active work's playback queue; the current entry falls back to its neighbour. */
internal fun AudioWorkViewModel.removePlaybackTrack(index: Int) {
    val state = uiState.value
    val streams = state.playbackStreams
    if (index !in streams.indices) return
    if (streams.size <= 1) {
        _messages.tryEmit("至少保留一条音轨")
        return
    }
    val current = state.playback?.currentTrackIndex ?: -1
    val updated = streams.filterIndexed { position, _ -> position != index }
    val target = when {
        current < 0 -> 0
        index < current -> current - 1
        index == current -> current.coerceAtMost(updated.lastIndex)
        else -> current
    }
    applyEditedTracks(updated, target, resetPosition = index == current)
}

internal fun remapAudioIndexAfterMove(current: Int, from: Int, to: Int): Int = when {
    current < 0 -> current
    current == from -> to
    from < current && to >= current -> current - 1
    from > current && to <= current -> current + 1
    else -> current
}

/** Drag target estimate for the reorder list, shared with unit tests. */
internal fun resolveAudioReorderTarget(start: Int, offsetPx: Float, rowHeightPx: Int, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    val shift = (offsetPx / rowHeightPx.coerceAtLeast(1)).roundToInt()
    return (start + shift).coerceIn(0, itemCount - 1)
}

private fun AudioWorkViewModel.applyEditedTracks(
    streams: List<VideoStream>,
    currentIndex: Int,
    resetPosition: Boolean,
) {
    val labels = streams.map { it.label }
    contentState.update { it.copy(editedStreams = streams, editedTrackLabels = labels) }
    val state = uiState.value.let { it.copy(playbackStreams = streams) }
    val detail = state.detail ?: return
    if (!state.isLoadedWorkActive) return
    val target = currentIndex.coerceIn(0, streams.lastIndex)
    val position = if (resetPosition) 0L else state.playback?.positionMs ?: 0L
    val wasPlaying = state.playback?.isPlaying == true
    playbackPort.play(
        AudioWorkPlayback(
            siteId = detail.item.siteId,
            mediaId = detail.item.id,
            workUrl = detail.item.url.ifBlank { route.url },
            title = detail.item.title,
            coverUrl = detail.item.coverUrl,
            streams = streams,
            trackLabels = labels,
            startTrackIndex = target,
            startPositionMs = position.coerceAtLeast(0L),
            queueToken = queueStore?.sessionFor(route.queueToken, siteId, route.mediaId)?.token,
        ),
    )
    if (!wasPlaying) playbackPort.pause()
}

internal fun AudioWorkViewModel.moveQueueItem(from: Int, to: Int) {
    val store = queueStore ?: return
    val session = store.sessionFor(route.queueToken, siteId, route.mediaId) ?: return
    store.move(session.token, from, to)
}

internal fun AudioWorkViewModel.removeQueueItem(index: Int) {
    val store = queueStore ?: return
    val session = store.sessionFor(route.queueToken, siteId, route.mediaId) ?: return
    if (index == session.currentIndex) {
        _messages.tryEmit("当前播放项不可移除")
        return
    }
    store.removeAt(session.token, index)
}
