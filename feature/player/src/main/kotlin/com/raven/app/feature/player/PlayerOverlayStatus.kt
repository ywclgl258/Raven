package com.raven.app.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBloubLoadingIndicator
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun BoxScope.PlayerWaitingOverlay(waitingLabel: String?) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    // 5. Buffering or loading spinner
    AnimatedVisibility(
        visible = waitingLabel != null,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenBloubLoadingIndicator(
                size = 36.dp,
                accentColor = colors.crimson,
            )
            waitingLabel?.let { label ->
                Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary)
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerErrorOverlay(
    uiState: PlayerUiState,
    onRetry: () -> Unit,
    onOpenLocalLibrary: () -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    activeError: String?,
    onOpenSiteChallenge: () -> Unit = {},
    canSwitchQuality: Boolean = false,
    onOpenQualitySheet: () -> Unit = {},
) {
    val motionReduced = LocalMotionReduced.current
    // 6. Error overlay inside video viewport
    AnimatedVisibility(
        visible = activeError != null,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier.align(Alignment.Center)
            .then(if (uiState.local.isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
            .padding(top = 60.dp),
    ) {
        if (activeError != null) {
            PlayerSurfaceErrorOverlay(
                message = activeError,
                requiresAuth = uiState.local.requiresAuth,
                ageConfirmation = uiState.local.ageConfirmation,
                hasExternalPlayers = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http"),
                onRetry = onRetry,
                onOpenLocalLibrary = onOpenLocalLibrary.takeIf { uiState.local.isLocalVideoMissing },
                onOpenSiteAccount = onOpenSiteAccount,
                onOpenExternalPlayers = onOpenExternalPlayers,
                challengeRequired = uiState.local.challengeRequired,
                supportsChallengeVerification = uiState.local.supportsChallengeVerification,
                onOpenSiteChallenge = onOpenSiteChallenge,
                canSwitchQuality = canSwitchQuality,
                onOpenQualitySheet = onOpenQualitySheet,
            )
        }
    }
}

@Composable
internal fun BoxScope.PlayerQueueOverlay(
    uiState: PlayerUiState,
    onConfirmQueueNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    // 7. End-of-video Sequential Queue Next confirmation overlay
    val queue = uiState.queue
    AnimatedVisibility(
        visible = uiState.showQueueNextOverlay && queue?.hasNext == true,
        enter = RavenMotion.overlayFadeEnter(motionReduced) + scaleIn(initialScale = 0.95f),
        exit = RavenMotion.overlayFadeExit(motionReduced),
        modifier = Modifier.align(Alignment.Center),
    ) {
        if (queue != null && queue.hasNext) {
            PlayerQueueEndedOverlay(
                queue = queue,
                onConfirmNext = onConfirmQueueNext,
                onEndQueue = onEndQueue,
                onOpenQueue = onOpenQueue,
                onCancelAutoContinue = onCancelAutoContinue,
            )
        }
    }
}

internal fun playerWaitingLabel(uiState: PlayerUiState, activeError: String?): String? {
    return when {
        uiState.local.isRefreshingExpiredStream -> "正在刷新播放地址…"
        activeError != null -> null
        uiState.local.isLoadingDetail -> "正在加载视频…"
        // 暂停/未意图播放时的 BUFFERING 不等于还在缓冲，继续显示会遮住播放键并让用户以为卡死。
        uiState.isBuffering && uiState.playWhenReady -> "正在缓冲…"
        // P1-V2: 仅在意图播放且尚未首帧/恢复期展示「正在恢复画面…」，关闭自动播放时始终露出中央播放键。
        uiState.isInitialized && uiState.playWhenReady && !uiState.isVideoFrameReady &&
            (uiState.isPlaying || uiState.videoRecoveryGeneration > 0L) -> "正在恢复画面…"
        else -> null
    }
}
