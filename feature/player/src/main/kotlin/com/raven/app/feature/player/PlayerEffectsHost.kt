package com.raven.app.feature.player

import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** 宿主生命周期副作用（前台轮询、队列导航、启动参数）所需的输入。 */
internal data class PlayerHostEffectParams(
    val sideEffects: Flow<PlayerSideEffect>,
    val pendingQueueNavigation: StateFlow<PlayerQueueNavigation?>,
    val deliverQueueNavigation: (Long, (PlayerSideEffect.QueueNavigation) -> Unit) -> Unit,
    val activeLaunchArgs: StateFlow<PlayerLaunchArgs?>,
    val runForegroundTicker: suspend () -> Unit,
    val setFullscreenState: (Boolean) -> Unit,
    val navigator: PlayerNavigator,
    val isInPipMode: Boolean,
    val snackbarHostState: SnackbarHostState,
)

/** 覆盖层副作用（面板开合、临时倍速、错误提示）所需的输入。 */
internal data class PlayerOverlayEffectParams(
    val setActiveSheetOpen: (Boolean) -> Unit,
    val stopTemporarySpeed: () -> Unit,
    val clearSeekPreviewFrame: () -> Unit,
    val retryLoad: () -> Unit,
    val clearNotice: () -> Unit,
    val uiState: PlayerUiState,
    val overlay: PlayerOverlayState,
    val zoom: PlayerViewportState,
    val isFullscreen: Boolean?,
    val onInteractiveOverlayChanged: (Boolean) -> Unit,
    val isTabletopPosture: Boolean,
)

/** 键盘与音量快捷键所需的输入。 */
internal data class PlayerKeyboardParams(
    val togglePlayPause: () -> Unit,
    val seekByConfiguredStep: (Boolean) -> Unit,
    val setSessionSpeed: (Float) -> Unit,
    val currentEffectiveSpeed: () -> Float,
    val currentPlayer: () -> ExoPlayer?,
    val registerKeyboardHandler: (((KeyEvent) -> Boolean)?) -> Unit,
    val audioManager: AudioManager?,
    val uiState: PlayerUiState,
    val overlay: PlayerOverlayState,
    val isInPipMode: Boolean,
)

/** Lifecycle effects, navigation and keyboard wiring for the video player screen. */
@Composable
internal fun rememberPlayerNavigationWithEffects(
    host: PlayerHostEffectParams,
    overlayEffects: PlayerOverlayEffectParams,
    keyboard: PlayerKeyboardParams,
    flushWatchProgress: suspend () -> Unit,
    effectiveFullscreen: Boolean,
    scope: CoroutineScope,
): PlayerNavigationActions {
    PlayerHostEffects(
        sideEffects = host.sideEffects,
        pendingQueueNavigation = host.pendingQueueNavigation,
        deliverQueueNavigation = host.deliverQueueNavigation,
        activeLaunchArgs = host.activeLaunchArgs,
        runForegroundTicker = host.runForegroundTicker,
        setFullscreenState = host.setFullscreenState,
        navigator = host.navigator,
        isInPipMode = host.isInPipMode,
        snackbarHostState = host.snackbarHostState,
    )
    PlayerOverlayEffects(
        setActiveSheetOpen = overlayEffects.setActiveSheetOpen,
        setFullscreenState = host.setFullscreenState,
        stopTemporarySpeed = overlayEffects.stopTemporarySpeed,
        clearSeekPreviewFrame = overlayEffects.clearSeekPreviewFrame,
        retryLoad = overlayEffects.retryLoad,
        clearNotice = overlayEffects.clearNotice,
        uiState = overlayEffects.uiState,
        overlay = overlayEffects.overlay,
        zoom = overlayEffects.zoom,
        isFullscreen = overlayEffects.isFullscreen,
        isInPipMode = host.isInPipMode,
        navigator = host.navigator,
        onInteractiveOverlayChanged = overlayEffects.onInteractiveOverlayChanged,
        isTabletopPosture = overlayEffects.isTabletopPosture,
    )
    val navigation = playerNavigationActions(
        setFullscreenState = host.setFullscreenState,
        flushWatchProgress = flushWatchProgress,
        navigator = host.navigator,
        uiState = overlayEffects.uiState,
        isInPipMode = host.isInPipMode,
        effectiveFullscreen = effectiveFullscreen,
        scope = scope,
        overlay = overlayEffects.overlay,
    )
    PlayerKeyboardControls(
        onTogglePlayPause = keyboard.togglePlayPause,
        onSeekByConfiguredStep = keyboard.seekByConfiguredStep,
        onSetSessionSpeed = keyboard.setSessionSpeed,
        currentEffectiveSpeed = keyboard.currentEffectiveSpeed,
        onToggleMute = {
            keyboard.currentPlayer()?.let { player ->
                if (player.volume > 0f) player.mute() else player.unmute()
            }
        },
        uiState = keyboard.uiState,
        overlay = keyboard.overlay,
        isInPipMode = keyboard.isInPipMode,
        registerKeyboardHandler = keyboard.registerKeyboardHandler,
        audioManager = keyboard.audioManager,
        toggleFullscreenAction = navigation.toggleFullscreen,
    )
    return navigation
}
