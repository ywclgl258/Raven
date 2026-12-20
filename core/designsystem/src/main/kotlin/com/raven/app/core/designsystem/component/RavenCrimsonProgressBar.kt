package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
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
                durationMillis = RavenMotion.NAV_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenCrimsonProgress",
    )
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight)
            .progressSemantics(clamped)
            .drawBehind {
                val width = size.width * animatedFraction.value.coerceIn(0f, 1f)
                val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                drawRect(colors.inkPrimary, alpha = 0.22f)
                drawRect(colors.crimson, topLeft = Offset(start, 0f), size = Size(width, size.height))
            },
    )
}
