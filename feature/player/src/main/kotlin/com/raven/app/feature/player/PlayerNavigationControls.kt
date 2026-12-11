package com.raven.app.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class PlayerNavigationActions(
    val toggleFullscreen: () -> Unit,
    val back: () -> Unit,
)

@Composable
internal fun playerNavigationActions(
    setFullscreenState: (Boolean) -> Unit,
    flushWatchProgress: suspend () -> Unit,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    isInPipMode: Boolean,
    effectiveFullscreen: Boolean,
    scope: CoroutineScope,
    overlay: PlayerOverlayState,
): PlayerNavigationActions {
    val enterFullscreenAction = {
        val landscape = if (uiState.videoWidth > 0 && uiState.videoHeight > 0) {
            uiState.videoWidth >= uiState.videoHeight
        } else {
            true
        }
        setFullscreenState(true)
        navigator.requestFullscreen(landscape = landscape)
    }

    val exitFullscreenAction = {
        setFullscreenState(false)
        navigator.exitFullscreen()
    }

    val toggleFullscreenAction = {
        if (effectiveFullscreen) exitFullscreenAction() else enterFullscreenAction()
    }
    val backAction: () -> Unit = {
        when {
            uiState.local.isLocked -> overlay.unlockPillTick++
            effectiveFullscreen -> exitFullscreenAction()
            else -> {
                scope.launch {
                    runCatching { flushWatchProgress() }
                        .onFailure { if (it is CancellationException) throw it }
                    navigator.onClose()
                }
            }
        }
    }

    BackHandler(enabled = !isInPipMode) {
        backAction()
    }
    return PlayerNavigationActions(toggleFullscreenAction, backAction)
}
