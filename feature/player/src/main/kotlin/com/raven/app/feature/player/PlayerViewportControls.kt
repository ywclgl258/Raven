package com.raven.app.feature.player

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenMotion
import java.util.Locale

@Composable
internal fun PlayerViewportControls(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    effectiveFullscreen: Boolean,
    seekPreviewFrame: Bitmap?,
    toggleFullscreenAction: () -> Unit,
    backAction: () -> Unit,
) {
    PlayerControlsOverlay(
        uiState = uiState.copy(isFullscreen = effectiveFullscreen),
        progressStateFlow = viewModel.progressState,
        controlsVisible = overlay.controlsVisible,
        unlockPillVisible = overlay.unlockPillVisible,
        scrubbingPreviewFrame = if (overlay.isScrubbing) seekPreviewFrame else null,
        onBackClick = backAction,
        onTogglePlayPause = {
            viewModel.togglePlayPause()
            overlay.controlsVisible = true
        },
        onScrubStart = {
            overlay.isScrubbing = true
            overlay.controlsVisible = true
        },
        onScrubPositionChange = { posMs ->
            viewModel.requestSeekPreviewFrame(posMs)
        },
        onScrubCommit = { posMs ->
            overlay.isScrubbing = false
            viewModel.clearSeekPreviewFrame()
            viewModel.seekTo(posMs)
        },
        onScrubCancel = {
            overlay.isScrubbing = false
            viewModel.clearSeekPreviewFrame()
        },
        onOpenAbLoopSheet = { overlay.activeSheet = PlayerSheet.AbLoop },
        onOpenSpeedSheet = { overlay.activeSheet = PlayerSheet.Speed },
        onOpenQualitySheet = {
            if (uiState.canChooseQuality) {
                overlay.activeSheet = PlayerSheet.Quality
            }
        },
        onToggleFullscreen = toggleFullscreenAction,
        onToggleLock = {
            viewModel.toggleLock()
            if (!uiState.isLocked) {
                overlay.controlsVisible = false
                overlay.unlockPillTick += 1
            } else {
                overlay.controlsVisible = true
            }
        },
        onRequestPip = {
            navigator.requestPip(viewModel.pipAspectRatioPair())
        },
        onOpenSettingsSheet = { overlay.activeSheet = PlayerSheet.Settings },
        onRetry = { viewModel.retryLoad() },
        onOpenLocalLibrary = navigator::openLocalLibrary,
        onOpenSiteAccount = {
            uiState.siteId?.let(navigator::openSiteAccount)
        },
        onOpenSiteChallenge = {
            uiState.siteId?.let { navigator.openSiteChallenge(it, uiState.url) }
        },
        onOpenExternalPlayers = { overlay.activeSheet = PlayerSheet.ExternalPlayers },
        onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
        onEndQueue = { viewModel.endQueue() },
        onOpenQueue = { overlay.activeSheet = PlayerSheet.Queue },
        onCancelAutoContinue = { viewModel.cancelAutoContinueCountdown() },
        onDismissNotice = { viewModel.clearNotice() },
        onUnlockTempSpeed = { viewModel.unlockTemporarySpeed() },
        onExecuteSkipPrompt = { viewModel.executeSkipPrompt() },
        onDismissSkipPrompt = { viewModel.dismissSkipPrompt() },
        onStopCast = { viewModel.cast.stop() },
        onCycleOrientationLock = { viewModel.playbackExtras.cycleOrientationLock() },
    )
}

@Composable
internal fun BoxScope.PlayerViewportIndicators(
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    effectiveFullscreen: Boolean,
    motionReduced: Boolean,
    seekPreviewFrame: Bitmap?,
    resetZoomAction: () -> Unit,
) {

    AnimatedVisibility(
        visible = zoom.zoomScale > 1.01f && !uiState.isLocked,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopEnd)
            .then(if (effectiveFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
            .padding(top = if (overlay.controlsVisible) 60.dp else 14.dp, end = 14.dp),
    ) {
        RavenCompactActionPill(
            text = String.format(Locale.US, "%.1f× 重置", zoom.zoomScale),
            onClick = resetZoomAction, leadingIcon = RavenIcons.Outlined.ZoomOutMap,
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_ZOOM_RESET_PILL),
        )
    }

    PlayerGestureHudOverlay(
        hudState = overlay.gestureHudState,
        previewFrame = if (overlay.gestureHudState is PlayerGestureHudState.Seek) seekPreviewFrame else null,
    )
}
