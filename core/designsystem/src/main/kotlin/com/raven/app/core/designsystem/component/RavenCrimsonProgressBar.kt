package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

/**
 * `2.5dp` HarmonyOS Brand progress bar for video resume & comic/photo reading progress.
 */
@Composable
fun RavenCrimsonProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    trackHeight: Dp = 2.5.dp,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val animatedFraction = animateFloatAsState(
        targetValue = clamped,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = 220,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenCrimsonProgress",
    )
    Box(
        modifier = modifier
            .height(trackHeight)
            .progressSemantics(clamped)
            .background(colors.inkPrimary.copy(alpha = 0.22f)),
    ) {
        if (clamped > 0f || animatedFraction.value > 0.002f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .graphicsLayer {
                        scaleX = animatedFraction.value.coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .background(colors.crimson),
            )
        }
    }
}
