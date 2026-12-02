package com.raven.app.feature.player

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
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
        onOpenSleepTimerSheet = { overlay.activeSheet = PlayerSheet.SleepTimer },
        onOpenSettingsSheet = { overlay.activeSheet = PlayerSheet.Settings },
        onRetry = { viewModel.retryLoad() },
        onOpenSiteAccount = {
            uiState.siteId?.let(navigator::openSiteAccount)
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
        onStopCast = { viewModel.stopCast() },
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
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    AnimatedVisibility(
        visible = zoom.zoomScale > 1.01f && !uiState.isLocked,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120)),
        modifier = Modifier
            .align(Alignment.TopEnd)
            .then(if (effectiveFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
            .padding(top = if (overlay.controlsVisible) 60.dp else 14.dp, end = 14.dp),
    ) {
        RavenFrostedBox(
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.crimson.copy(alpha = 0.55f),
            modifier = Modifier
                .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                resetZoomAction()
            }
                .testTag(PlayerTestTags.PLAYER_ZOOM_RESET_PILL),
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.ZoomOutMap,
                    contentDescription = null,
                    tint = colors.crimson,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = String.format(Locale.US, "%.1f× 重置", zoom.zoomScale),
                    style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
            }
        }
    }

    PlayerGestureHudOverlay(
        hudState = overlay.gestureHudState,
        previewFrame = if (overlay.gestureHudState is PlayerGestureHudState.Seek) seekPreviewFrame else null,
    )
}
