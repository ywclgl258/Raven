package com.raven.app.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenVisualHud
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun PlayerSkipRipple(
    doubleTapSkip: PlayerGestureHudState.DoubleTapSkip?,
    rippleProgress: Animatable<Float, AnimationVector1D>,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    if (doubleTapSkip != null && !motionReduced) {
        val isForward = doubleTapSkip.forward
        val glowColor = colors.crimson
        Canvas(modifier = Modifier.fillMaxSize()) {
            val p = rippleProgress.value
            if (p > 0f && p < 1f) {
                val alpha = (1f - p) * 0.24f
                val centerX = if (isForward) size.width * 0.92f else size.width * 0.08f
                val centerY = size.height * 0.5f
                val radius = size.minDimension * (0.28f + 0.52f * p)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = alpha),
                            glowColor.copy(alpha = alpha * 0.35f),
                            Color.Transparent,
                        ),
                        center = Offset(centerX, centerY),
                        radius = radius.coerceAtLeast(1f),
                    ),
                    radius = radius.coerceAtLeast(1f),
                    center = Offset(centerX, centerY),
                )
            }
        }
    }
}

@Composable
internal fun PlayerGestureHudContent(
    hudState: PlayerGestureHudState,
    previewFrame: Bitmap?,
    displayedHud: PlayerGestureHudState,
    visible: Boolean,
) {
    val motionReduced = LocalMotionReduced.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedVisibility(
            visible = hudState is PlayerGestureHudState.Seek && previewFrame != null,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
        ) {
            val frame = previewFrame
            val seekState = hudState as? PlayerGestureHudState.Seek
            if (frame != null && seekState != null) {
                SeekPreviewThumbnailCard(
                    bitmap = frame,
                    timestampLabel = RavenFormatters.formatDurationMs(seekState.targetMs),
                )
            }
        }

        PlayerGestureReadout(displayedHud, visible)
    }
}

@Immutable
sealed interface PlayerGestureHudState {
    data object Hidden : PlayerGestureHudState

    data class Seek(
        val targetMs: Long,
        val durationMs: Long,
        val deltaMs: Long,
    ) : PlayerGestureHudState

    data class Brightness(val fraction: Float) : PlayerGestureHudState

    data class Volume(val fraction: Float) : PlayerGestureHudState

    data class DoubleTapSkip(
        val forward: Boolean,
        val stepSeconds: Int,
        val pulseKey: Int = 0,
    ) : PlayerGestureHudState
}

/**
 * Centered visual gesture HUD built on [RavenVisualHud] plus an optional `160x90` seek-frame
 * thumbnail from the current video's seek preview source.
 */
@Composable
internal fun PlayerGestureHudOverlay(
    hudState: PlayerGestureHudState,
    previewFrame: Bitmap?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var lastActiveHud by remember { mutableStateOf<PlayerGestureHudState>(PlayerGestureHudState.Hidden) }
    if (hudState !is PlayerGestureHudState.Hidden) {
        lastActiveHud = hudState
    }
    val visible = hudState !is PlayerGestureHudState.Hidden
    val displayedHud = if (visible) hudState else lastActiveHud

    val doubleTapSkip = hudState as? PlayerGestureHudState.DoubleTapSkip
    val rippleProgress = remember { Animatable(0f) }
    LaunchedEffect(doubleTapSkip) {
        if (doubleTapSkip != null && !motionReduced) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = RavenMotion.HUD_DISMISS_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            )
        } else {
            rippleProgress.snapTo(0f)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        PlayerSkipRipple(doubleTapSkip, rippleProgress)

        PlayerGestureHudContent(hudState, previewFrame, displayedHud, visible)
    }
}
