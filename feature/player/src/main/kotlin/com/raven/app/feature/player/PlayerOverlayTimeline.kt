package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
) {
    val motionReduced = LocalMotionReduced.current
    // 2c. Bottom scrim + scrubber (slides cleanly from bottom edge; collects high-freq progress ONLY when visible!)
    AnimatedVisibility(
        visible = showChrome,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideInVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideOutVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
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
        )
    }
}
