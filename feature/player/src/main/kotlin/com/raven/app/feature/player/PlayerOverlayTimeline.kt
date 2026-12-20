package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.PlayerTimelineOverlay(
    state: PlayerControlsOverlayState,
    transport: PlayerControlsOverlayTransportActions,
    showPlayButton: Boolean,
    showChrome: Boolean,
    onHeightChanged: (Int) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = showChrome,
        enter = RavenMotion.mediaChromeEnter(motionReduced),
        exit = RavenMotion.mediaChromeExit(motionReduced),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val uiState = state.uiState
        val liveProgress = state.progressStateFlow?.collectAsStateWithLifecycle()?.value
        val barState = if (liveProgress != null) {
            uiState.copy(
                positionMs = liveProgress.positionMs,
                bufferedPositionMs = liveProgress.bufferedPositionMs,
                durationMs = maxOf(uiState.durationMs, liveProgress.durationMs),
            )
        } else {
            uiState
        }
        PlayerBottomBar(
            uiState = barState,
            previewFrame = state.scrubbingPreviewFrame,
            transport = transport,
            showPlayButton = showPlayButton,
            modifier = Modifier.onSizeChanged { onHeightChanged(it.height) },
        )
    }
}
