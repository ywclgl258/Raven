package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioRepeatMode

internal data class AudioPanelDerivedState(
    val active: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isEnded: Boolean,
    val hasStreams: Boolean,
    val errorText: String?,
    val statusLine: String?,
    val positionMs: Long,
    val durationMs: Long,
    val canSeekBack: Boolean,
    val canSeekForward: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
    val trackCount: Int,
)

internal fun resolveAudioPanelState(ui: AudioWorkUiState): AudioPanelDerivedState {
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val tracks = ui.tracks
    val previewIndex = ui.previewTrackIndex
    val currentTrack = tracks.getOrNull(previewIndex)
    val durationMs = if (active) playback.durationMs else 0L
    val positionMs = when {
        active -> playback.positionMs
        ui.savedResume != null -> ui.savedResume.positionMs
        else -> 0L
    }
    val statusLine = currentTrack?.let { track ->
        val statusPrefix = when {
            active && playback.isBuffering -> "缓冲中 · "
            active -> ""
            ui.savedResume != null -> "上次听到 · "
            else -> ""
        }
        "$statusPrefix${previewIndex + 1}/${tracks.size} · ${track.title}"
    }
    val isEnded = active && !playback.isPlaying && !playback.isBuffering &&
        durationMs > 0L && positionMs >= (durationMs - 500L).coerceAtLeast(0L) &&
        previewIndex >= tracks.lastIndex.coerceAtLeast(0)
    val repeatAll = ui.repeatMode == AudioRepeatMode.REPEAT_ALL
    return AudioPanelDerivedState(
        active = active,
        isPlaying = active && playback.isPlaying,
        isBuffering = active && playback.isBuffering,
        isEnded = isEnded,
        hasStreams = tracks.isNotEmpty(),
        errorText = if (active) playback.errorMessage else ui.loadError,
        statusLine = statusLine,
        positionMs = positionMs,
        durationMs = durationMs,
        canSeekBack = active && (durationMs > 0L || positionMs > 0L),
        canSeekForward = active && durationMs > 0L,
        canPrev = active && tracks.size > 1 && (previewIndex > 0 || repeatAll),
        canNext = tracks.size > 1 && (!active || previewIndex < tracks.lastIndex || repeatAll),
        trackCount = tracks.size,
    )
}
