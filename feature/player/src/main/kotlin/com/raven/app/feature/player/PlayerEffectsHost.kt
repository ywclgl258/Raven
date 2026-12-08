package com.raven.app.feature.player

import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Lifecycle effects, navigation and keyboard wiring for the video player screen. */
@Composable
internal fun PlayerEffectsHost(
    sideEffects: Flow<PlayerSideEffect>,
    pendingQueueNavigation: StateFlow<PlayerQueueNavigation?>,
    deliverQueueNavigation: (Long, (PlayerSideEffect.QueueNavigation) -> Unit) -> Unit,
    activeLaunchArgs: StateFlow<PlayerLaunchArgs?>,
    runForegroundTicker: suspend () -> Unit,
    setFullscreenState: (Boolean) -> Unit,
    setActiveSheetOpen: (Boolean) -> Unit,
    stopTemporarySpeed: () -> Unit,
    clearSeekPreviewFrame: () -> Unit,
    retryLoad: () -> Unit,
    clearNotice: () -> Unit,
    togglePlayPause: () -> Unit,
    seekByConfiguredStep: (Boolean) -> Unit,
    setSessionSpeed: (Float) -> Unit,
    currentEffectiveSpeed: () -> Float,
    currentPlayer: () -> ExoPlayer?,
    flushWatchProgress: suspend () -> Unit,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    isInPipMode: Boolean,
    isFullscreen: Boolean?,
    effectiveFullscreen: Boolean,
    scope: CoroutineScope,
    onInteractiveOverlayChanged: (Boolean) -> Unit,
    isTabletopPosture: Boolean,
    registerKeyboardHandler: (((KeyEvent) -> Boolean)?) -> Unit,
    audioManager: AudioManager?,
    snackbarHostState: SnackbarHostState,
): PlayerNavigationActions {
    PlayerHostEffects(
        sideEffects = sideEffects,
        pendingQueueNavigation = pendingQueueNavigation,
        deliverQueueNavigation = deliverQueueNavigation,
        activeLaunchArgs = activeLaunchArgs,
        runForegroundTicker = runForegroundTicker,
        setFullscreenState = setFullscreenState,
        navigator = navigator,
        isInPipMode = isInPipMode,
        snackbarHostState = snackbarHostState,
    )
    PlayerOverlayEffects(
        setActiveSheetOpen = setActiveSheetOpen,
        setFullscreenState = setFullscreenState,
        stopTemporarySpeed = stopTemporarySpeed,
        clearSeekPreviewFrame = clearSeekPreviewFrame,
        retryLoad = retryLoad,
        clearNotice = clearNotice,
        uiState = uiState,
        overlay = overlay,
        zoom = zoom,
        isFullscreen = isFullscreen,
        isInPipMode = isInPipMode,
        onInteractiveOverlayChanged = onInteractiveOverlayChanged,
        isTabletopPosture = isTabletopPosture,
    )
    val navigation = playerNavigationActions(
        setFullscreenState = setFullscreenState,
        flushWatchProgress = flushWatchProgress,
        navigator = navigator,
        uiState = uiState,
        isInPipMode = isInPipMode,
        effectiveFullscreen = effectiveFullscreen,
        scope = scope,
        overlay = overlay,
    )
    PlayerKeyboardControls(
        onTogglePlayPause = togglePlayPause,
        onSeekByConfiguredStep = seekByConfiguredStep,
        onSetSessionSpeed = setSessionSpeed,
        currentEffectiveSpeed = currentEffectiveSpeed,
        onToggleMute = {
            currentPlayer()?.let { player ->
                if (player.volume > 0f) player.mute() else player.unmute()
            }
        },
        uiState = uiState,
        overlay = overlay,
        isInPipMode = isInPipMode,
        registerKeyboardHandler = registerKeyboardHandler,
        audioManager = audioManager,
        toggleFullscreenAction = navigation.toggleFullscreen,
    )
    return navigation
}
