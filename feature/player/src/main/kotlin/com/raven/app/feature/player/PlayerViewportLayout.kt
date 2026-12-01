package com.raven.app.feature.player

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
    viewportModifier: Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resetZoomAction = { resetPlayerZoom(zoom, motionReduced, scope) }
    val seekPreviewFrame by viewModel.seekPreviewFrame.collectAsStateWithLifecycle()
    Box(
        modifier = viewportModifier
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
    }
}
