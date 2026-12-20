package com.raven.app.feature.player

import android.graphics.Bitmap
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PlayerViewportLayout(
    seekPreviewFrameFlow: StateFlow<Bitmap?>,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    effectiveFullscreen: Boolean,
    audioManager: AudioManager?,
    brightness: MutableFloatState,
    scope: CoroutineScope,
    navigation: PlayerNavigationActions,
    gestureActions: PlayerGestureActions,
    viewportActions: PlayerViewportActions,
    movableMediaSurface: @Composable () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resetZoomAction = { resetPlayerZoom(zoom, motionReduced, scope) }
    val seekPreviewFrame by seekPreviewFrameFlow.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.local.orientationLock) {
        navigator.applyOrientationLock(uiState.local.orientationLock)
    }
    Box(
        modifier = modifier
            .clipToBounds()
            .background(colors.canvas)
            .playerZoomGestures(uiState, zoom, resetZoomAction),
    ) {
        movableMediaSurface()

        if (!uiState.isVideoFrameReady &&
            uiState.coverUrl.isNotBlank() &&
            uiState.local.loadError == null &&
            uiState.playbackError == null
        ) {
            RavenImage(
                url = uiState.coverUrl,
                siteId = uiState.siteId,
                contentScale = ContentScale.Fit,
                showErrorIcon = false,
                modifier = Modifier.fillMaxSize(),
            )
        }

        PlayerBrightFrameDimLayer(
            overlay = overlay,
            locked = uiState.local.isLocked,
            motionReduced = motionReduced,
        )

        PlayerGestureBindings(
            gestureActions, navigator, uiState, overlay,
            audioManager, brightness, scope, navigation.toggleFullscreen,
        )

        PlayerViewportControls(
            viewportActions, navigator, uiState, overlay, effectiveFullscreen,
            seekPreviewFrame, navigation.toggleFullscreen, navigation.back,
        )

        PlayerViewportIndicators(
            uiState, overlay, zoom, effectiveFullscreen,
            motionReduced, seekPreviewFrame, resetZoomAction,
        )

        PlayerDiagnosticsHud(
            loadDiagnostics = viewportActions.snapshot.playbackDiagnostics,
            visible = uiState.local.showDiagnosticsHud && !uiState.local.isLocked,
            modifier = Modifier
                .align(Alignment.TopStart)
                .then(if (effectiveFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
                .padding(top = if (overlay.controlsVisible) 60.dp else 14.dp, start = 14.dp),
        )
    }
}
