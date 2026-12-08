package com.raven.app.feature.player

import android.graphics.Bitmap
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
    Box(
        modifier = modifier
            .clipToBounds()
            .background(colors.canvas)
            .playerZoomGestures(uiState, zoom, resetZoomAction),
    ) {
        movableMediaSurface()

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
    }
}
