package com.raven.app.feature.player

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.media.playback.PlayerExternalSubtitle

@Composable
internal fun rememberPlayerMediaSurface(
    currentPlayer: () -> ExoPlayer?,
    uiState: PlayerUiState,
    zoom: PlayerViewportState,
    isInPipMode: Boolean,
    resizeMode: VideoResizeMode,
    onVideoBoundsChanged: (android.graphics.Rect) -> Unit,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    externalSubtitle: PlayerExternalSubtitle?,
    frameSamplingEnabled: Boolean,
    onFrameLuminance: (Float) -> Unit,
): @Composable () -> Unit {
    val currentPipState by rememberUpdatedState(isInPipMode)
    // Observe active ExoPlayer instance (re-evaluated whenever initialization/stream changes)
    val exoPlayer: ExoPlayer? = remember(
        uiState.isInitialized,
        uiState.currentStream,
        uiState.siteId,
        uiState.mediaId,
    ) {
        currentPlayer()
    }

    val currentExoPlayer by rememberUpdatedState(exoPlayer)
    val currentKeepScreenOn by rememberUpdatedState(uiState.isPlaying)
    val currentVideoRecoveryGeneration by rememberUpdatedState(uiState.videoRecoveryGeneration)
    val currentResizeMode by rememberUpdatedState(resizeMode)
    val currentMirrored by rememberUpdatedState(zoom.mirrored)
    val currentSubtitlesEnabled by rememberUpdatedState(uiState.canLoadExternalSubtitle && uiState.subtitlesEnabled)
    val currentExternalSubtitle by rememberUpdatedState(externalSubtitle.takeIf { uiState.externalSubtitleSelected })
    val currentSubtitleAppearance by rememberUpdatedState(subtitleAppearance)
    val currentSubtitleOffsetMs by rememberUpdatedState(subtitleOffsetMs)
    val currentBoundsCallback by rememberUpdatedState(onVideoBoundsChanged)
    val currentFrameSamplingEnabled by rememberUpdatedState(frameSamplingEnabled)
    val currentOnFrameLuminance by rememberUpdatedState(onFrameLuminance)

    return remember {
        movableContentOf {
            Media3PlayerSurface(
                player = currentExoPlayer,
                keepScreenOn = currentKeepScreenOn,
                videoRecoveryGeneration = currentVideoRecoveryGeneration,
                resizeMode = currentResizeMode,
                mirrored = currentMirrored,
                externalSubtitle = currentExternalSubtitle,
                subtitlesEnabled = currentSubtitlesEnabled,
                subtitleAppearance = currentSubtitleAppearance,
                subtitleOffsetMs = currentSubtitleOffsetMs,
                frameSamplingEnabled = currentFrameSamplingEnabled,
                onFrameLuminance = currentOnFrameLuminance,
                transformProvider = { zoom.zoomScale to zoom.panOffset },
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        if (!currentPipState) {
                            val b = coords.boundsInWindow()
                            if (b.width > 0f && b.height > 0f) {
                                currentBoundsCallback(
                                    android.graphics.Rect(
                                        b.left.toInt(),
                                        b.top.toInt(),
                                        b.right.toInt(),
                                        b.bottom.toInt(),
                                    ),
                                )
                            }
                        }
                    },
            )
        }
    }
}
