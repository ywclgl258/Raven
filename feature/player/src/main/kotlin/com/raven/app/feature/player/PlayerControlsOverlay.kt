package com.raven.app.feature.player

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource

/**
 * Full player overlay stack: frosted top/bottom control chrome, A-B marked scrubber, lock mode
 * unlock pill, long-press temporary speed pill, notice toast, buffering indicator, playback error
 * card, and end-of-video sequential queue confirmation card.
 */
@Composable
internal fun PlayerControlsOverlay(
    state: PlayerControlsOverlayState,
    transport: PlayerControlsOverlayTransportActions,
    chrome: PlayerControlsOverlayChromeActions,
    errors: PlayerControlsOverlayErrorActions,
    queue: PlayerControlsOverlayQueueActions,
    prompts: PlayerControlsOverlayPromptActions,
    modifier: Modifier = Modifier,
) {
    val uiState = state.uiState
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val activeError = playerOverlayErrorMessage(uiState)
    Box(modifier = modifier.fillMaxSize()) {
        if (uiState.local.isLocked) {
            PlayerLockedControls(uiState, state.unlockPillVisible, chrome.onToggleLock, activeError)
            return@Box
        }

        val waitingLabel = playerWaitingLabel(uiState, activeError)
        val showChrome = (state.controlsVisible || activeError != null) && !uiState.showQueueNextOverlay
        val showTransport = showChrome && activeError == null
        var timelineHeightPx by remember { mutableIntStateOf(0) }
        val timelineHeight = with(LocalDensity.current) { timelineHeightPx.toDp() }

        PlayerHeaderOverlay(
            uiState, chrome.onBackClick, chrome.onToggleLock, chrome.onRequestPip,
            chrome.onOpenSettingsSheet, chrome.onCycleOrientationLock, showChrome, supportsPip && activeError == null,
        )
        PlayerPlayButtonOverlay(uiState, transport.onTogglePlayPause, activeError, waitingLabel, showChrome)
        PlayerTimelineOverlay(
            uiState, state.scrubbingPreviewFrame, transport.onTogglePlayPause, transport.onScrubStart,
            transport.onScrubPositionChange, transport.onScrubCommit, transport.onOpenSpeedSheet,
            transport.onOpenQualitySheet, transport.onToggleFullscreen, state.progressStateFlow,
            transport.onScrubCancel, transport.onOpenAbLoopSheet, showTransport,
            onHeightChanged = { timelineHeightPx = it },
        )

        PlayerTemporarySpeedOverlay(uiState, chrome.onUnlockTempSpeed, showTransport)
        PlayerNoticeOverlay(uiState, prompts.onDismissNotice, showTransport)
        PlayerCastOverlay(uiState, prompts.onStopCast, activeError, showChrome)
        PlayerSkipOverlay(
            uiState, prompts.onExecuteSkipPrompt, prompts.onDismissSkipPrompt,
            activeError, showChrome, timelineHeight,
        )
        PlayerDowngradePromptOverlay(
            uiState, prompts.onConfirmDowngradePrompt, prompts.onDismissDowngradePrompt,
            activeError, showChrome, timelineHeight,
        )

        PlayerWaitingOverlay(waitingLabel)
        PlayerErrorOverlay(
            uiState = uiState,
            onRetry = errors.onRetry,
            onOpenLocalLibrary = errors.onOpenLocalLibrary,
            onOpenSiteAccount = errors.onOpenSiteAccount,
            onOpenExternalPlayers = errors.onOpenExternalPlayers,
            activeError = activeError,
            onOpenSiteChallenge = errors.onOpenSiteChallenge,
            canSwitchQuality = uiState.canChooseQuality && !uiState.local.isLocalVideoMissing,
            onOpenQualitySheet = transport.onOpenQualitySheet,
        )
        PlayerQueueOverlay(
            uiState, queue.onConfirmQueueNext, queue.onEndQueue, queue.onOpenQueue,
            queue.onCancelAutoContinue,
        )
    }
}

/** Resolves the blocking error banner text; a refresh in flight suppresses the previous error. */
@Composable
private fun playerOverlayErrorMessage(uiState: PlayerUiState): String? {
    val message = if (uiState.local.isLocalVideoMissing) {
        stringResource(R.string.player_local_video_missing)
    } else {
        uiState.local.loadError ?: uiState.playbackError
    }
    return message.takeUnless { uiState.local.isRefreshingExpiredStream }
}
