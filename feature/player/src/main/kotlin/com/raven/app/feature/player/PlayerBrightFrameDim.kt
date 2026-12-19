package com.raven.app.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RAVEN_BRIGHT_BACKDROP_DIM_ALPHA
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.isBrightFrameLuminance

/**
 * v4.0 Clear-glass bright-backdrop dimming: overlays a 35% canvas scrim over bright video frames
 * while player chrome or gesture HUD is on screen. Draw-phase read keeps recomposition scoped.
 */
@Composable
internal fun PlayerBrightFrameDimLayer(
    overlay: PlayerOverlayState,
    locked: Boolean,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    val visible = shouldDimBrightPlayerFrame(
        controlsVisible = overlay.controlsVisible,
        isScrubbing = overlay.isScrubbing,
        gestureHudVisible = overlay.gestureHudState !is PlayerGestureHudState.Hidden,
        locked = locked,
        frameLuminance = overlay.frameLuminance,
    )
    val dimAlpha = animateFloatAsState(
        targetValue = if (visible) RAVEN_BRIGHT_BACKDROP_DIM_ALPHA else 0f,
        animationSpec = if (motionReduced) snap() else tween(
            durationMillis = RavenDuration.Micro,
            easing = RavenMotion.FluidEaseOut,
        ),
        label = "playerBrightFrameDim",
    )
    Box(
        modifier = Modifier.fillMaxSize().drawBehind {
            val alpha = dimAlpha.value
            if (alpha > 0.001f) drawRect(color = colors.canvas.copy(alpha = alpha))
        },
    )
}

internal fun shouldDimBrightPlayerFrame(
    controlsVisible: Boolean,
    isScrubbing: Boolean,
    gestureHudVisible: Boolean,
    locked: Boolean,
    frameLuminance: Float,
): Boolean = !locked &&
    (controlsVisible || isScrubbing || gestureHudVisible) &&
    isBrightFrameLuminance(frameLuminance)