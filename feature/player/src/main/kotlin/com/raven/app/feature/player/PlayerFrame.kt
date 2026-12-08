package com.raven.app.feature.player

import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.PlayerExternalSubtitle
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Media surface, adaptive layout and modal host for the video player screen. */
@Composable
internal fun PlayerFrame(
    externalSubtitleFlow: StateFlow<PlayerExternalSubtitle?>,
    subtitleOffsetMsFlow: StateFlow<Int>,
    currentPlayer: () -> ExoPlayer?,
    seekPreviewFrameFlow: StateFlow<Bitmap?>,
    onPickedSubtitle: (String, Uri) -> Unit,
    navigator: PlayerNavigator,
    modifier: Modifier,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    snackbarHostState: SnackbarHostState,
    isInPipMode: Boolean,
    onVideoBoundsChanged: (android.graphics.Rect) -> Unit,
    effectiveFullscreen: Boolean,
    isTabletopPosture: Boolean,
    resizeMode: VideoResizeMode,
    audioManager: AudioManager?,
    brightness: MutableFloatState,
    scope: CoroutineScope,
    navigation: PlayerNavigationActions,
    viewportActions: PlayerViewportActions,
    gestureActions: PlayerGestureActions,
    tabletopActions: PlayerTabletopActions,
    modalActions: PlayerModalActions,
    detailActions: PlayerDetailActions,
) {
    val externalSubtitle by externalSubtitleFlow.collectAsStateWithLifecycle()
    val subtitleOffsetMs by subtitleOffsetMsFlow.collectAsStateWithLifecycle()
    val subtitleAppearance = PlayerSubtitleAppearance(
        sizePercent = (uiState.subtitleFontScale * 100f).roundToInt().coerceIn(50, 200),
        bottomPercent = (uiState.subtitleBottomMarginFraction * 100f).roundToInt().coerceIn(0, 30),
        strokeAlpha = uiState.subtitleStrokeAlpha.coerceIn(0f, 1f),
    )
    val pickSubtitle = rememberSubtitlePicker(
        onPickedSubtitle = onPickedSubtitle,
        navigator = navigator,
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        scope = scope,
    )
    val movableMediaSurface = rememberPlayerMediaSurface(
        currentPlayer = currentPlayer,
        uiState = uiState,
        zoom = zoom,
        isInPipMode = isInPipMode,
        resizeMode = resizeMode,
        onVideoBoundsChanged = onVideoBoundsChanged,
        subtitleAppearance = subtitleAppearance,
        subtitleOffsetMs = subtitleOffsetMs,
        externalSubtitle = externalSubtitle,
    )
    if (isInPipMode) {
        PlayerPipViewport(modifier, movableMediaSurface)
        return
    }
    PlayerFrameLayout(
        modifier, uiState, overlay, zoom, snackbarHostState, effectiveFullscreen, isTabletopPosture,
        resizeMode, audioManager, brightness, scope, navigation, viewportActions, gestureActions,
        tabletopActions, modalActions, detailActions, subtitleAppearance, subtitleOffsetMs,
        pickSubtitle, movableMediaSurface, seekPreviewFrameFlow, navigator,
    )
}

/** Adaptive layout + modal host for the video player screen. */
@Composable
private fun PlayerFrameLayout(
    modifier: Modifier,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    snackbarHostState: SnackbarHostState,
    effectiveFullscreen: Boolean,
    isTabletopPosture: Boolean,
    resizeMode: VideoResizeMode,
    audioManager: AudioManager?,
    brightness: MutableFloatState,
    scope: CoroutineScope,
    navigation: PlayerNavigationActions,
    viewportActions: PlayerViewportActions,
    gestureActions: PlayerGestureActions,
    tabletopActions: PlayerTabletopActions,
    modalActions: PlayerModalActions,
    detailActions: PlayerDetailActions,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    pickSubtitle: () -> Unit,
    movableMediaSurface: @Composable () -> Unit,
    seekPreviewFrameFlow: StateFlow<Bitmap?>,
    navigator: PlayerNavigator,
) {
    val playerViewportContent: @Composable (Modifier) -> Unit = { viewportModifier ->
        PlayerViewportLayout(
            seekPreviewFrameFlow = seekPreviewFrameFlow,
            navigator = navigator,
            uiState = uiState,
            overlay = overlay,
            zoom = zoom,
            effectiveFullscreen = effectiveFullscreen,
            audioManager = audioManager,
            brightness = brightness,
            scope = scope,
            navigation = navigation,
            gestureActions = gestureActions,
            viewportActions = viewportActions,
            movableMediaSurface = movableMediaSurface,
            modifier = viewportModifier,
        )
    }
    val detailPaneContent: @Composable (Boolean, Modifier) -> Unit = { compactRelated, paneModifier ->
        PlayerDetailBindings(detailActions, uiState, compactRelated, paneModifier)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LocalRavenColors.current.canvas)
            .testTag(PlayerTestTags.PLAYER_SCREEN),
    ) {
        PlayerAdaptiveLayout(
            tabletopActions = tabletopActions,
            uiState = uiState,
            overlay = overlay,
            effectiveFullscreen = effectiveFullscreen,
            isTabletopPosture = isTabletopPosture,
            playerViewportContent = playerViewportContent,
            detailPaneContent = detailPaneContent,
        )
        PlayerSnackbar(snackbarHostState)
        PlayerModalHost(
            actions = modalActions,
            navigator = navigator,
            uiState = uiState,
            overlay = overlay,
            zoom = zoom,
            resizeMode = resizeMode,
            subtitleAppearance = subtitleAppearance,
            subtitleOffsetMs = subtitleOffsetMs,
            pickSubtitle = pickSubtitle,
        )
    }
}
