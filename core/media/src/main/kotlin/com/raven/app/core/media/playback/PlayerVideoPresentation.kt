@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class PlayerVideoPresentation(
    private val state: MutableStateFlow<PlayerEngineState>,
    private val clockMs: () -> Long,
    private val tryFallbackToCompatibleStream: (String) -> Boolean,
    private val suggestDowngrade: (String) -> Boolean = { false },
) {
    private var noFrameSinceMs = -1L
    private var recoveryAttempted = false
    private var fallbackSuggested = false

    fun reset() {
        resetWatchdog()
        recoveryAttempted = false
        fallbackSuggested = false
        state.update { it.copy(isVideoFrameReady = false) }
    }

    fun resetWatchdog() {
        noFrameSinceMs = -1L
    }

    fun snapshot(player: ExoPlayer, clearError: Boolean, displayingVideo: Boolean) {
        val snapshot = state.value
        val position = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.takeIf { it > 0L } ?: snapshot.durationMs
        val playbackState = player.playbackState
        val isPlaying = player.isPlaying
        state.update { current ->
            current.copy(
                isInitialized = true,
                isPlaying = isPlaying,
                playWhenReady = player.playWhenReady,
                isBuffering = playbackState == Player.STATE_BUFFERING,
                playbackState = playbackState,
                positionMs = position,
                bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
                durationMs = duration,
                playbackSpeed = player.playbackParameters.speed,
                errorMessage = if (clearError) null else current.errorMessage,
                errorCode = if (clearError) null else current.errorCode,
            )
        }
        // Audio can advance the playback clock even when the decoder has discarded every video frame.
        if (displayingVideo && isPlaying && playbackState == Player.STATE_READY &&
            player.videoFormat != null && !state.value.isVideoFrameReady
        ) {
            checkWatchdog()
        } else {
            resetWatchdog()
        }
    }

    private fun checkWatchdog() {
        val now = clockMs()
        if (noFrameSinceMs < 0L) {
            noFrameSinceMs = now
            return
        }
        if (now - noFrameSinceMs < PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS) return
        noFrameSinceMs = now
        if (!recoveryAttempted) {
            recoveryAttempted = true
            RavenLog.w("Player", "Black-screen watchdog triggered a surface rebind")
            state.update { it.copy(videoRecoveryGeneration = it.videoRecoveryGeneration + 1L) }
            return
        }
        if (!fallbackSuggested) {
            fallbackSuggested = true
            if (!tryFallbackToCompatibleStream("当前画质长时间无画面")) {
                suggestDowngrade("长时间无画面")
            }
        }
    }
}
