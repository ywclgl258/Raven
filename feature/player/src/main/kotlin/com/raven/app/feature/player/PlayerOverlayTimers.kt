package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.raven.app.core.designsystem.component.rememberTouchExplorationEnabled
import com.raven.app.core.designsystem.state.RavenPlayerPosture
import com.raven.app.core.designsystem.state.shouldAutoHidePlayerControls
import kotlinx.coroutines.delay

private const val CONTROLS_AUTO_HIDE_MS: Long = 4_500L
private const val UNLOCK_PILL_AUTO_HIDE_MS: Long = 3_000L
private const val NOTICE_AUTO_DISMISS_MS: Long = 3_500L

@Composable
internal fun PlayerOverlayTimers(
    onClearNotice: () -> Unit,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    isInPipMode: Boolean,
    isTabletopPosture: Boolean = false,
) {
    val touchExplorationEnabled = rememberTouchExplorationEnabled()
    val posture = when {
        isInPipMode -> RavenPlayerPosture.PIP
        isTabletopPosture -> RavenPlayerPosture.TABLETOP
        uiState.local.isFullscreen -> RavenPlayerPosture.FULLSCREEN
        else -> RavenPlayerPosture.PORTRAIT
    }
    val allowAutoHide = !touchExplorationEnabled && (
        shouldAutoHidePlayerControls(posture, touchExplorationEnabled) ||
            posture == RavenPlayerPosture.PORTRAIT
        )

    // Auto-hide controls after 4.5s while playing (disabled when TalkBack is active)
    LaunchedEffect(
        overlay.controlsVisible,
        uiState.isPlaying,
        overlay.activeSheet,
        overlay.isScrubbing,
        isInPipMode,
        uiState.local.isLocked,
        allowAutoHide,
        overlay.controlsInteractionTick,
    ) {
        if (allowAutoHide &&
            overlay.controlsVisible &&
            uiState.isPlaying &&
            overlay.activeSheet == null &&
            !overlay.isScrubbing &&
            !isInPipMode &&
            !uiState.local.isLocked
        ) {
            delay(CONTROLS_AUTO_HIDE_MS)
            overlay.controlsVisible = false
        }
    }

    // Auto-fade lock unlock pill after 3s (tapping surface reveals it again)
    LaunchedEffect(uiState.local.isLocked, overlay.unlockPillTick, touchExplorationEnabled) {
        if (uiState.local.isLocked) {
            overlay.unlockPillVisible = true
            if (!touchExplorationEnabled) {
                delay(UNLOCK_PILL_AUTO_HIDE_MS)
                overlay.unlockPillVisible = false
            }
        } else {
            overlay.unlockPillVisible = true
        }
    }

    // Auto-dismiss transient surface notices (refresh / resume / loop)
    LaunchedEffect(uiState.noticeMessage) {
        if (!uiState.noticeMessage.isNullOrBlank()) {
            delay(NOTICE_AUTO_DISMISS_MS)
            onClearNotice()
        }
    }
}
