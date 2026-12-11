package com.raven.app.feature.player

import android.graphics.Bitmap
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
    onOpenSettingsSheet: () -> Unit,
    onRetry: () -> Unit,
    onOpenLocalLibrary: () -> Unit,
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
    onOpenSiteChallenge: () -> Unit = {},
    onCycleOrientationLock: () -> Unit = {},
) {
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val activeError = playerOverlayErrorMessage(uiState)
    Box(modifier = modifier.fillMaxSize()) {
        if (uiState.local.isLocked) {
            PlayerLockedControls(uiState, unlockPillVisible, onToggleLock, activeError)
            return@Box
        }

        val waitingLabel = playerWaitingLabel(uiState, activeError)
        val showChrome = controlsVisible && !uiState.showQueueNextOverlay
        var timelineHeightPx by remember { mutableIntStateOf(0) }
        val timelineHeight = with(LocalDensity.current) { timelineHeightPx.toDp() }

        PlayerHeaderOverlay(
            uiState, onBackClick, onToggleLock, onRequestPip,
            onOpenSettingsSheet, onCycleOrientationLock, showChrome, supportsPip,
        )
        PlayerPlayButtonOverlay(uiState, onTogglePlayPause, activeError, waitingLabel, showChrome)
        PlayerTimelineOverlay(
            uiState, scrubbingPreviewFrame, onTogglePlayPause, onScrubStart,
            onScrubPositionChange, onScrubCommit, onOpenSpeedSheet, onOpenQualitySheet,
            onToggleFullscreen, progressStateFlow, onScrubCancel, onOpenAbLoopSheet,
            showChrome,
            onHeightChanged = { timelineHeightPx = it },
        )

        PlayerTemporarySpeedOverlay(uiState, onUnlockTempSpeed, showChrome)
        PlayerNoticeOverlay(uiState, onDismissNotice, showChrome)
        PlayerCastOverlay(uiState, onStopCast, activeError, showChrome)
        PlayerSkipOverlay(uiState, onExecuteSkipPrompt, onDismissSkipPrompt, activeError, showChrome, timelineHeight)

        PlayerWaitingOverlay(waitingLabel)
        PlayerErrorOverlay(
            uiState, onRetry, onOpenLocalLibrary, onOpenSiteAccount, onOpenExternalPlayers,
            activeError, onOpenSiteChallenge,
        )
        PlayerQueueOverlay(uiState, onConfirmQueueNext, onEndQueue, onOpenQueue, onCancelAutoContinue)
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
