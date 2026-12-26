package com.raven.app.feature.player

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Live sleep-timer countdown scoped to [VideoPlayerScreen] so 500ms ticks only recompose timer leaves. */
internal val LocalPlayerSleepTimerState = staticCompositionLocalOf<StateFlow<PlayerSleepTimerState>?> { null }

/**
 * Full-featured HarmonyOS Dark × Apple HIG × Netflix Cinema video player screen.
 *
 * - Strictly binds active progress/A-B loop/sleep-timer/stall polling to
 *   `repeatOnLifecycle(Lifecycle.State.STARTED)` (zero background idle polling).
 * - Adapts seamlessly between portrait, wide-screen split (`>= 840dp`), fullscreen, lock mode,
 *   and PiP mode (`isInPipMode == true` hides all overlays & detail pane cleanly).
 * - Switches related videos and sequential queue items IN-PLACE without stacking Activities.
 */
@Composable
fun VideoPlayerScreen(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    modifier: Modifier = Modifier,
    isInPipMode: Boolean = false,
    isFullscreen: Boolean? = null,
    onVideoBoundsChanged: (android.graphics.Rect) -> Unit = {},
    onInteractiveOverlayChanged: (Boolean) -> Unit = {},
    registerKeyboardHandler: (((KeyEvent) -> Boolean)?) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.structuralUiState.collectAsStateWithLifecycle()
    val overlay = remember { PlayerOverlayState() }
    val mirror = rememberSaveable { mutableStateOf(false) }
    val zoom = remember { PlayerViewportState(mirror) }
    val snackbarHostState = remember { SnackbarHostState() }
    val isTabletopPosture = currentWindowAdaptiveInfoV2().windowPosture.isTabletop
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val brightness = remember(context) {
        mutableFloatStateOf(readSystemBrightnessFraction(context))
    }
    val effectiveFullscreen = isFullscreen ?: uiState.local.isFullscreen
    val resizeMode = VideoResizeMode.fromName(uiState.defaultResizeMode)
    val viewportActions = remember(viewModel) { playerViewportActions(viewModel) }
    val gestureActions = remember(viewModel) { playerGestureActions(viewModel) }
    val tabletopActions = remember(viewModel) { playerTabletopActions(viewModel) }
    val modalActions = remember(viewModel) { playerModalActions(viewModel) }
    // playerDetailActions only captures uiState.siteId inside click lambdas.
    val detailActions = remember(viewModel, navigator, overlay, uiState.siteId) {
        playerDetailActions(viewModel, navigator, uiState, overlay)
    }
    val navigation = rememberPlayerNavigationWithEffects(
        host = PlayerHostEffectParams(
            sideEffects = viewModel.sideEffects, pendingQueueNavigation = viewModel.pendingQueueNavigation,
            deliverQueueNavigation = viewModel::deliverQueueNavigation, activeLaunchArgs = viewModel.activeLaunchArgs,
            runForegroundTicker = viewModel::runForegroundTicker, setFullscreenState = viewModel::setFullscreenState,
            navigator = navigator, isInPipMode = isInPipMode, snackbarHostState = snackbarHostState,
        ),
        overlayEffects = PlayerOverlayEffectParams(
            setActiveSheetOpen = viewModel::setActiveSheetOpen, stopTemporarySpeed = viewModel::stopTemporarySpeed,
            clearSeekPreviewFrame = viewModel::clearSeekPreviewFrame, retryLoad = viewModel::retryLoad,
            clearNotice = viewModel::clearNotice, uiState = uiState, overlay = overlay, zoom = zoom,
            isFullscreen = isFullscreen, onInteractiveOverlayChanged = onInteractiveOverlayChanged,
            isTabletopPosture = isTabletopPosture,
        ),
        keyboard = PlayerKeyboardParams(
            togglePlayPause = viewModel::togglePlayPause, seekByConfiguredStep = viewModel::seekByConfiguredStep,
            setSessionSpeed = viewModel::setSessionSpeed,
            currentEffectiveSpeed = { viewModel.uiState.value.effectivePlaybackSpeed },
            currentPlayer = viewModel::currentPlayer, registerKeyboardHandler = registerKeyboardHandler,
            audioManager = audioManager, uiState = uiState, overlay = overlay, isInPipMode = isInPipMode,
        ),
        flushWatchProgress = viewModel::flushWatchProgress, effectiveFullscreen = effectiveFullscreen,
        scope = scope,
    )
    CompositionLocalProvider(LocalPlayerSleepTimerState provides viewModel.sleepTimerState) {
        PlayerFrame(
            media = playerFrameMedia(viewModel, isInPipMode, onVideoBoundsChanged, resizeMode, brightness, scope),
            surface = playerFrameSurface(uiState, overlay, zoom, snackbarHostState, effectiveFullscreen, audioManager, isTabletopPosture, navigator),
            actions = playerFrameActions(navigation, viewportActions, gestureActions, tabletopActions, modalActions, detailActions),
            modifier = modifier,
        )
    }
}

private fun playerFrameMedia(
    viewModel: PlayerViewModel,
    isInPipMode: Boolean,
    onVideoBoundsChanged: (android.graphics.Rect) -> Unit,
    resizeMode: VideoResizeMode,
    brightness: MutableFloatState,
    scope: CoroutineScope,
): PlayerFrameMediaState = PlayerFrameMediaState(
    externalSubtitleFlow = viewModel.externalSubtitle,
    subtitleOffsetMsFlow = viewModel.subtitleOffsetMs,
    currentPlayer = viewModel::currentPlayer,
    seekPreviewFrameFlow = viewModel.seekPreviewFrame,
    onPickedSubtitle = viewModel::loadPickedSubtitle,
    isInPipMode = isInPipMode,
    onVideoBoundsChanged = onVideoBoundsChanged,
    resizeMode = resizeMode,
    brightness = brightness,
    scope = scope,
)

private fun playerFrameSurface(
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    snackbarHostState: SnackbarHostState,
    effectiveFullscreen: Boolean,
    audioManager: AudioManager?,
    isTabletopPosture: Boolean,
    navigator: PlayerNavigator,
): PlayerFrameSurfaceState = PlayerFrameSurfaceState(
    uiState = uiState,
    overlay = overlay,
    zoom = zoom,
    snackbarHostState = snackbarHostState,
    effectiveFullscreen = effectiveFullscreen,
    isTabletopPosture = isTabletopPosture,
    audioManager = audioManager,
    navigator = navigator,
)

private fun playerFrameActions(
    navigation: PlayerNavigationActions,
    viewportActions: PlayerViewportActions,
    gestureActions: PlayerGestureActions,
    tabletopActions: PlayerTabletopActions,
    modalActions: PlayerModalActions,
    detailActions: PlayerDetailActions,
): PlayerFrameActions = PlayerFrameActions(
    navigation = navigation,
    viewportActions = viewportActions,
    gestureActions = gestureActions,
    tabletopActions = tabletopActions,
    modalActions = modalActions,
    detailActions = detailActions,
)
