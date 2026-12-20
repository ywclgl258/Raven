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
    actions: PlayerViewportActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    effectiveFullscreen: Boolean,
    seekPreviewFrame: Bitmap?,
    toggleFullscreenAction: () -> Unit,
    backAction: () -> Unit,
) {
    PlayerControlsOverlay(
        state = playerOverlayState(actions, uiState, overlay, effectiveFullscreen, seekPreviewFrame),
        transport = playerOverlayTransport(actions, uiState, overlay, toggleFullscreenAction),
        chrome = playerOverlayChrome(actions, navigator, uiState, overlay, backAction),
        errors = playerOverlayErrors(actions, navigator, uiState, overlay),
        queue = playerOverlayQueue(actions, overlay),
        prompts = playerOverlayPrompts(actions),
    )
}

private fun playerOverlayState(
    actions: PlayerViewportActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    effectiveFullscreen: Boolean,
    seekPreviewFrame: Bitmap?,
): PlayerControlsOverlayState = PlayerControlsOverlayState(
    uiState = uiState.copy(local = uiState.local.copy(isFullscreen = effectiveFullscreen)),
    progressStateFlow = actions.snapshot.progressStateFlow,
    controlsVisible = overlay.controlsVisible,
    unlockPillVisible = overlay.unlockPillVisible,
    scrubbing = overlay.isScrubbing,
    scrubbingPreviewFrame = if (overlay.isScrubbing) seekPreviewFrame else null,
)

private fun playerOverlayTransport(
    actions: PlayerViewportActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    toggleFullscreenAction: () -> Unit,
): PlayerControlsOverlayTransportActions = PlayerControlsOverlayTransportActions(
    onAddBookmark = {
        overlay.markControlsInteraction()
        overlay.activeSheet = PlayerSheet.BookmarkEditor(initialPositionMs = actions.transport.currentPlaybackPositionMs())
    },
    onSeekByStep = { forward ->
        actions.transport.seekByConfiguredStep(forward)
        overlay.markControlsInteraction()
    },
    onTogglePlayPause = {
        actions.transport.togglePlayPause()
        overlay.controlsVisible = true
        overlay.markControlsInteraction()
    },
    onScrubStart = {
        overlay.isScrubbing = true
        overlay.controlsVisible = true
        overlay.markControlsInteraction()
    },
    onScrubPositionChange = { posMs ->
        actions.transport.requestSeekPreviewFrame(posMs)
        overlay.markControlsInteraction()
    },
    onScrubCommit = { posMs ->
        overlay.isScrubbing = false
        actions.transport.clearSeekPreviewFrame()
        actions.transport.seekTo(posMs)
        overlay.markControlsInteraction()
    },
    onScrubCancel = {
        overlay.isScrubbing = false
        actions.transport.clearSeekPreviewFrame()
        overlay.markControlsInteraction()
    },
    onOpenSeekTime = {
        overlay.markControlsInteraction()
        overlay.activeSheet = PlayerSheet.SeekTime(actions.transport.currentPlaybackPositionMs())
    },
    onOpenSpeedSheet = {
        overlay.markControlsInteraction()
        overlay.activeSheet = PlayerSheet.Speed
    },
    onOpenQualitySheet = {
        overlay.markControlsInteraction()
        if (uiState.canChooseQuality) {
            overlay.activeSheet = PlayerSheet.Quality
        }
    },
    onToggleFullscreen = {
        overlay.markControlsInteraction()
        toggleFullscreenAction()
    },
    onOpenAbLoopSheet = {
        overlay.markControlsInteraction()
        overlay.activeSheet = PlayerSheet.AbLoop
    },
)

private fun playerOverlayChrome(
    actions: PlayerViewportActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    backAction: () -> Unit,
): PlayerControlsOverlayChromeActions = PlayerControlsOverlayChromeActions(
    onBackClick = backAction,
    onToggleLock = {
        actions.transport.toggleLock()
        if (!uiState.local.isLocked) {
            overlay.controlsVisible = false
            overlay.unlockPillTick += 1
        } else {
            overlay.controlsVisible = true
            overlay.markControlsInteraction()
        }
    },
    onRequestPip = {
        overlay.markControlsInteraction()
        navigator.requestPip(actions.transport.pipAspectRatioPair())
    },
    onOpenSettingsSheet = {
        overlay.markControlsInteraction()
        overlay.activeSheet = PlayerSheet.Settings
    },
    onUnlockTempSpeed = {
        overlay.markControlsInteraction()
        actions.prompts.unlockTemporarySpeed()
    },
    onCycleOrientationLock = {
        overlay.markControlsInteraction()
        actions.prompts.cycleOrientationLock()
    },
)

private fun playerOverlayErrors(
    actions: PlayerViewportActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
): PlayerControlsOverlayErrorActions = PlayerControlsOverlayErrorActions(
    onRetry = { actions.transport.retryLoad() },
    onOpenLocalLibrary = navigator::openLocalLibrary,
    onOpenSiteAccount = {
        uiState.siteId?.let(navigator::openSiteAccount)
    },
    onOpenSiteChallenge = {
        uiState.siteId?.let { navigator.openSiteChallenge(it, uiState.url) }
    },
    onOpenExternalPlayers = { overlay.activeSheet = PlayerSheet.ExternalPlayers },
)

private fun playerOverlayQueue(
    actions: PlayerViewportActions,
    overlay: PlayerOverlayState,
): PlayerControlsOverlayQueueActions = PlayerControlsOverlayQueueActions(
    onConfirmQueueNext = { actions.transport.confirmAdvanceQueue() },
    onEndQueue = { actions.transport.endQueue() },
    onOpenQueue = { overlay.activeSheet = PlayerSheet.Queue },
    onCancelAutoContinue = { actions.transport.cancelAutoContinueCountdown() },
)

private fun playerOverlayPrompts(
    actions: PlayerViewportActions,
): PlayerControlsOverlayPromptActions = PlayerControlsOverlayPromptActions(
    onDismissNotice = { actions.prompts.clearNotice() },
    onExecuteSkipPrompt = { actions.prompts.executeSkipPrompt() },
    onDismissSkipPrompt = { actions.prompts.dismissSkipPrompt() },
    onConfirmDowngradePrompt = { actions.prompts.confirmDowngradePrompt() },
    onDismissDowngradePrompt = { actions.prompts.dismissDowngradePrompt() },
    onStopCast = { actions.prompts.stopCast() },
)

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
        visible = zoom.zoomScale > 1.01f && !uiState.local.isLocked,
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
