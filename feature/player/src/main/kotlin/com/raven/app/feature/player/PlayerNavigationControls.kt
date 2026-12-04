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
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    isInPipMode: Boolean,
    effectiveFullscreen: Boolean,
    scope: CoroutineScope,
): PlayerNavigationActions {
    val enterFullscreenAction = {
        val landscape = if (uiState.videoWidth > 0 && uiState.videoHeight > 0) {
            uiState.videoWidth >= uiState.videoHeight
        } else {
            true
        }
        viewModel.setFullscreenState(true)
        navigator.requestFullscreen(landscape = landscape)
    }

    val exitFullscreenAction = {
        viewModel.setFullscreenState(false)
        navigator.exitFullscreen()
    }

    val toggleFullscreenAction = {
        if (effectiveFullscreen) exitFullscreenAction() else enterFullscreenAction()
    }
    val backAction: () -> Unit = {
        when {
            uiState.isLocked -> {
                // 锁屏态拦截返回，保持锁定，仅通过“解锁画面”胶囊主动解锁，防止全面屏手势误触解锁
                Unit
            }
            effectiveFullscreen -> exitFullscreenAction()
            else -> {
                scope.launch {
                    runCatching { viewModel.flushWatchProgress() }
                        .onFailure { if (it is CancellationException) throw it }
                    navigator.onClose()
                }
            }
        }
    }

    // Back-key unlocks screen in Lock Mode, exits fullscreen when fullscreen, or closes player cleanly
    BackHandler(enabled = !isInPipMode) {
        backAction()
    }
    return PlayerNavigationActions(toggleFullscreenAction, backAction)
}
