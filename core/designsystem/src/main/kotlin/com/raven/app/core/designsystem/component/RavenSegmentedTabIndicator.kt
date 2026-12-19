package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenElevation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

internal val SegmentInset = 3.dp
internal val SegmentInnerShape = RavenShapes.CapsuleShape

internal fun segmentIndicatorTranslation(animatedIndex: Float, count: Int, segmentWidthPx: Float): Float {
    if (count <= 0 || !segmentWidthPx.isFinite() || segmentWidthPx <= 0f || !animatedIndex.isFinite()) return 0f
    return segmentWidthPx * animatedIndex.coerceIn(0f, (count - 1).toFloat())
}

@Composable
internal fun BoxScope.RavenSegmentedTabIndicator(
    segmentWidth: Dp,
    itemCount: Int,
    selectedIndex: Int,
    animatedIndexProvider: () -> Float,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val tabMotionBoost = rememberRavenMotionBoost(trigger = selectedIndex)
    val indicatorBgBrush = remember(colors.surface3, colors.surface2, darkTheme, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.surface3, colors.surface3))
        } else if (darkTheme) {
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.21f),
                0.52f to Color.White.copy(alpha = 0.09f),
                1f to Color.White.copy(alpha = 0.145f),
            )
        } else {
            Brush.verticalGradient(
                0f to colors.surface3,
                0.55f to colors.surface2.copy(alpha = 0.94f),
                1f to colors.surface2,
            )
        }
    }
    val indicatorRimBrush = remember(colors.outlineSubtle, darkTheme, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.outlineSubtle, colors.outlineSubtle))
        } else {
            Brush.linearGradient(
                0f to Color.White.copy(alpha = if (darkTheme) 0.44f else 0.72f),
                0.40f to Color.White.copy(alpha = if (darkTheme) 0.06f else 0.16f),
                0.72f to Color.White.copy(alpha = if (darkTheme) 0.05f else 0.14f),
                1f to Color.White.copy(alpha = if (darkTheme) 0.24f else 0.42f),
            )
        }
    }
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .width(segmentWidth)
            .fillMaxHeight()
            .ravenMotionFrameRate(active = tabMotionBoost, withLayer = false)
            .graphicsLayer {
                val idx = animatedIndexProvider()
                translationX = direction * segmentIndicatorTranslation(idx, itemCount, size.width)
                val frac = abs(idx - floor(idx))
                val stretch = sin(frac * PI.toFloat())
                scaleX = 1f + 0.10f * stretch
                scaleY = 1f - 0.035f * stretch
            }
            .padding(SegmentInset)
            .ravenElevation(RavenElevationLevel.Control, cornerRadius = 24.dp)
            .clip(SegmentInnerShape)
            .background(indicatorBgBrush)
            .border(0.55.dp, indicatorRimBrush, SegmentInnerShape),
    )
}
