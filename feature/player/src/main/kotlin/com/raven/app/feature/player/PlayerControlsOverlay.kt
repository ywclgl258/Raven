package com.raven.app.feature.player

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.StateFlow

/**
 * Full player overlay stack: frosted top/bottom control chrome, A-B marked scrubber, lock mode
 * unlock pill, long-press temporary speed pill, notice toast, buffering indicator, playback error
 * card, and end-of-video sequential queue confirmation card.
 */
@Composable
internal fun PlayerControlsOverlay(
    uiState: PlayerUiState,
    controlsVisible: Boolean,
    unlockPillVisible: Boolean,
    scrubbingPreviewFrame: Bitmap?,
    onBackClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onRetry: () -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onConfirmQueueNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    progressStateFlow: StateFlow<PlayerProgressSnapshot>? = null,
    onScrubCancel: () -> Unit = {},
    onOpenAbLoopSheet: () -> Unit = {},
    onUnlockTempSpeed: () -> Unit = {},
    onExecuteSkipPrompt: () -> Unit = {},
    onDismissSkipPrompt: () -> Unit = {},
    onStopCast: () -> Unit = {},
) {
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    val activeError = (uiState.loadError ?: uiState.playbackError).takeUnless { uiState.isRefreshingExpiredStream }
    Box(modifier = modifier.fillMaxSize()) {

        if (uiState.isLocked) {
            PlayerLockedControls(uiState, unlockPillVisible, onToggleLock, activeError)
            return@Box
        }

        val waitingLabel = playerWaitingLabel(uiState, activeError)

        val showChrome = controlsVisible && !uiState.showQueueNextOverlay

        PlayerHeaderOverlay(
            uiState, onBackClick, onToggleLock, onRequestPip, onOpenSleepTimerSheet,
            onOpenSettingsSheet, onOpenQueue, showChrome, supportsPip,
        )

        PlayerPlayButtonOverlay(uiState, onTogglePlayPause, activeError, waitingLabel, showChrome)

        PlayerTimelineOverlay(
            uiState, scrubbingPreviewFrame, onTogglePlayPause, onScrubStart,
            onScrubPositionChange, onScrubCommit, onOpenSpeedSheet, onOpenQualitySheet,
            onToggleFullscreen, progressStateFlow, onScrubCancel, onOpenAbLoopSheet,
            showChrome,
        )

        PlayerTemporarySpeedOverlay(uiState, onUnlockTempSpeed, showChrome)

        PlayerNoticeOverlay(uiState, onDismissNotice, showChrome)

        PlayerCastOverlay(uiState, onStopCast, activeError, showChrome)

        PlayerSkipOverlay(uiState, onExecuteSkipPrompt, onDismissSkipPrompt, activeError, showChrome)

        PlayerWaitingOverlay(waitingLabel)

        PlayerErrorOverlay(uiState, onRetry, onOpenSiteAccount, onOpenExternalPlayers, activeError)

        PlayerQueueOverlay(uiState, onConfirmQueueNext, onEndQueue, onOpenQueue, onCancelAutoContinue)
    }
}
