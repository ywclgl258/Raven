package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun BoxScope.PlayerTimelineOverlay(
    uiState: PlayerUiState,
    scrubbingPreviewFrame: Bitmap?,
    onTogglePlayPause: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    progressStateFlow: StateFlow<PlayerProgressSnapshot>?,
    onScrubCancel: () -> Unit,
    onOpenAbLoopSheet: () -> Unit,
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
        val liveProgress = if (progressStateFlow != null) {
            progressStateFlow.collectAsStateWithLifecycle().value
        } else {
            null
        }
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
            previewFrame = scrubbingPreviewFrame,
            onTogglePlayPause = onTogglePlayPause,
            onScrubStart = onScrubStart,
            onScrubPositionChange = onScrubPositionChange,
            onScrubCommit = onScrubCommit,
            onScrubCancel = onScrubCancel,
            onOpenAbLoopSheet = onOpenAbLoopSheet,
            onOpenSpeedSheet = onOpenSpeedSheet,
            onOpenQualitySheet = onOpenQualitySheet,
            onToggleFullscreen = onToggleFullscreen,
            modifier = Modifier.onSizeChanged { onHeightChanged(it.height) },
        )
    }
}
