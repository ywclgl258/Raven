package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

/** Media surface, adaptive layout and modal host for the video player screen. */
@Composable
internal fun PlayerFrame(
    media: PlayerFrameMediaState,
    surface: PlayerFrameSurfaceState,
    actions: PlayerFrameActions,
    modifier: Modifier = Modifier,
) {
    val externalSubtitle by media.externalSubtitleFlow.collectAsStateWithLifecycle()
    val subtitleOffsetMs by media.subtitleOffsetMsFlow.collectAsStateWithLifecycle()
    val subtitleAppearance = PlayerSubtitleAppearance(
        sizePercent = (surface.uiState.subtitleFontScale * 100f).roundToInt().coerceIn(50, 200),
        bottomPercent = (surface.uiState.subtitleBottomMarginFraction * 100f).roundToInt().coerceIn(0, 30),
        strokeAlpha = surface.uiState.subtitleStrokeAlpha.coerceIn(0f, 1f),
    )
    val pickSubtitle = rememberSubtitlePicker(
        onPickedSubtitle = media.onPickedSubtitle,
        navigator = surface.navigator,
        uiState = surface.uiState,
        snackbarHostState = surface.snackbarHostState,
        scope = media.scope,
    )
    val hudNeedsBrightnessSample by remember(
        media.isInPipMode,
        surface.uiState.local.isLocked,
        surface.overlay,
    ) {
        derivedStateOf {
            !media.isInPipMode &&
                !surface.uiState.local.isLocked &&
                (surface.overlay.controlsVisible ||
                    surface.overlay.isScrubbing ||
                    surface.overlay.gestureHudState !is PlayerGestureHudState.Hidden)
        }
    }
    val movableMediaSurface = rememberPlayerMediaSurface(
        currentPlayer = media.currentPlayer,
        uiState = surface.uiState,
        zoom = surface.zoom,
        isInPipMode = media.isInPipMode,
        resizeMode = media.resizeMode,
        onVideoBoundsChanged = media.onVideoBoundsChanged,
        subtitleAppearance = subtitleAppearance,
        subtitleOffsetMs = subtitleOffsetMs,
        externalSubtitle = externalSubtitle,
        frameSamplingEnabled = hudNeedsBrightnessSample,
        onFrameLuminance = { luminance -> surface.overlay.frameLuminance = luminance },
    )
    if (media.isInPipMode) {
        PlayerPipViewport(modifier, movableMediaSurface)
        return
    }
    PlayerFrameLayout(
        modifier = modifier,
        state = PlayerFrameLayoutState(
            uiState = surface.uiState,
            overlay = surface.overlay,
            zoom = surface.zoom,
            snackbarHostState = surface.snackbarHostState,
            effectiveFullscreen = surface.effectiveFullscreen,
            isTabletopPosture = surface.isTabletopPosture,
            resizeMode = media.resizeMode,
            audioManager = surface.audioManager,
            brightness = media.brightness,
            scope = media.scope,
            subtitleAppearance = subtitleAppearance,
            subtitleOffsetMs = subtitleOffsetMs,
            pickSubtitle = pickSubtitle,
            movableMediaSurface = movableMediaSurface,
            seekPreviewFrameFlow = media.seekPreviewFrameFlow,
            navigator = surface.navigator,
        ),
        actions = actions,
    )
}

/** Adaptive layout + modal host for the video player screen. */
@Composable
private fun PlayerFrameLayout(
    state: PlayerFrameLayoutState,
    actions: PlayerFrameActions,
    modifier: Modifier = Modifier,
) {
    val playerViewportContent: @Composable (Modifier) -> Unit = { viewportModifier ->
        PlayerViewportLayout(
            seekPreviewFrameFlow = state.seekPreviewFrameFlow,
            navigator = state.navigator,
            uiState = state.uiState,
            overlay = state.overlay,
            zoom = state.zoom,
            effectiveFullscreen = state.effectiveFullscreen,
            audioManager = state.audioManager,
            brightness = state.brightness,
            scope = state.scope,
            navigation = actions.navigation,
            gestureActions = actions.gestureActions,
            viewportActions = actions.viewportActions,
            movableMediaSurface = state.movableMediaSurface,
            modifier = viewportModifier,
        )
    }
    val detailState = key(state.uiState.siteId, state.uiState.mediaId) { rememberLazyListState() }
    val detailPaneContent: @Composable (Boolean, Modifier) -> Unit = { compactRelated, paneModifier ->
        PlayerDetailBindings(actions.detailActions, state.uiState, compactRelated, paneModifier, detailState)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LocalRavenColors.current.canvas)
            .testTag(PlayerTestTags.PLAYER_SCREEN),
    ) {
        PlayerAdaptiveLayout(
            tabletopActions = actions.tabletopActions,
            uiState = state.uiState,
            overlay = state.overlay,
            effectiveFullscreen = state.effectiveFullscreen,
            isTabletopPosture = state.isTabletopPosture,
            playerViewportContent = playerViewportContent,
            detailPaneContent = detailPaneContent,
        )
        PlayerSnackbar(state.snackbarHostState)
        PlayerModalHost(
            actions = actions.modalActions,
            navigator = state.navigator,
            uiState = state.uiState,
            overlay = state.overlay,
            zoom = state.zoom,
            resizeMode = state.resizeMode,
            subtitleAppearance = state.subtitleAppearance,
            subtitleOffsetMs = state.subtitleOffsetMs,
            pickSubtitle = state.pickSubtitle,
        )
    }
}
