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
) {
    private var lastPositionMs = -1L
    private var lastGeneration = -1L
    private var noFrameSinceMs = -1L
    private var recoveryAttempted = false

    fun reset() {
        resetWatchdog()
        recoveryAttempted = false
        lastPositionMs = -1L
        lastGeneration = -1L
        state.update { it.copy(isVideoFrameReady = false) }
    }

    /** Resets frame-ready tracking when returning from background audio and re-enabling the video track. */
    fun onVideoTrackRestored() {
        resetWatchdog()
        lastPositionMs = -1L
        lastGeneration = -1L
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
        val hasVideoFormat = player.videoFormat != null
        val hasFreshVideoPosition = hasVideoFormat && playbackState == Player.STATE_READY &&
            (lastGeneration != snapshot.videoRecoveryGeneration || position != lastPositionMs)
        if (hasVideoFormat) {
            lastPositionMs = position
            lastGeneration = snapshot.videoRecoveryGeneration
        }
        val frameReady = snapshot.isVideoFrameReady || hasFreshVideoPosition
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
                isVideoFrameReady = current.isVideoFrameReady || hasFreshVideoPosition,
                errorMessage = if (clearError) null else current.errorMessage,
                errorCode = if (clearError) null else current.errorCode,
            )
        }
        if (frameReady || !displayingVideo) {
            resetWatchdog()
        } else if (playbackState == Player.STATE_READY && isPlaying && snapshot.videoWidth == 0) {
            checkWatchdog(snapshot)
        }
    }

    private fun checkWatchdog(snapshot: PlayerEngineState) {
        val now = clockMs()
        if (noFrameSinceMs < 0L) {
            noFrameSinceMs = now
            return
        }
        if (now - noFrameSinceMs < PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS) return
        noFrameSinceMs = now
        if (!tryFallbackToCompatibleStream("当前画质长时间无画面") && !recoveryAttempted) {
            recoveryAttempted = true
            RavenLog.w("Player", "black-screen watchdog triggering surface rebind for ${snapshot.siteId?.value}/${snapshot.mediaId}")
            state.update { it.copy(videoRecoveryGeneration = it.videoRecoveryGeneration + 1L) }
        }
    }
}
