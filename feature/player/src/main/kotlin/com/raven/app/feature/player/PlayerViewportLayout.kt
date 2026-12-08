package com.raven.app.feature.player

import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun PlayerViewportLayout(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    effectiveFullscreen: Boolean,
    audioManager: AudioManager?,
    brightness: MutableFloatState,
    scope: CoroutineScope,
    navigation: PlayerNavigationActions,
    movableMediaSurface: @Composable () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resetZoomAction = { resetPlayerZoom(zoom, motionReduced, scope) }
    val seekPreviewFrame by viewModel.seekPreviewFrame.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.orientationLock) {
        navigator.applyOrientationLock(uiState.orientationLock)
    }
    Box(
        modifier = modifier
            .clipToBounds()
            .background(colors.canvas)
            .playerZoomGestures(uiState, zoom, resetZoomAction),
    ) {
        movableMediaSurface()

        PlayerGestureBindings(
            viewModel, navigator, uiState, overlay,
            audioManager, brightness, scope, navigation.toggleFullscreen,
        )

        PlayerViewportControls(
            viewModel, navigator, uiState, overlay, effectiveFullscreen,
            seekPreviewFrame, navigation.toggleFullscreen, navigation.back,
        )

        PlayerViewportIndicators(
            uiState, overlay, zoom, effectiveFullscreen,
            motionReduced, seekPreviewFrame, resetZoomAction,
        )

        PlayerDiagnosticsHud(
            viewModel = viewModel,
            visible = uiState.showDiagnosticsHud && !uiState.isLocked,
            modifier = Modifier
                .align(Alignment.TopStart)
                .then(if (effectiveFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
                .padding(top = if (overlay.controlsVisible) 60.dp else 14.dp, start = 14.dp),
        )
    }
}
