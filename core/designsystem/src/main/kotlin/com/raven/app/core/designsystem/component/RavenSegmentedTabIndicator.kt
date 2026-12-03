package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency

internal val SegmentInset = 3.dp
internal val SegmentInnerShape = RoundedCornerShape(9.dp)

internal fun segmentIndicatorTranslation(animatedIndex: Float, count: Int, segmentWidthPx: Float): Float {
    if (count <= 0 || !segmentWidthPx.isFinite() || segmentWidthPx <= 0f || !animatedIndex.isFinite()) return 0f
    return segmentWidthPx * animatedIndex.coerceIn(0f, (count - 1).toFloat())
}

@Immutable
internal data class SpringUnderlineBounds(
    val leftPx: Float,
    val rightPx: Float,
) {
    val widthPx: Float get() = (rightPx - leftPx).coerceAtLeast(0f)
    val isValid: Boolean get() = leftPx.isFinite() && rightPx.isFinite() && rightPx > leftPx
}

/**
 * Resolves the physical horizontal `[leftPx, rightPx]` bounds of the dual-spring underline inside
 * a track of width `count * segmentWidthPx`.
 *
 * When resting (`leadingIndex == trailingIndex`), the indicator stays centered at [baseBarWidthPx].
 * During transitions, the faster leading spring arrives ahead of the softer trailing spring so the
 * underline stretches toward the target tab and contracts smoothly on arrival.
 */
internal fun resolveSpringUnderlineBounds(
    leadingIndex: Float,
    trailingIndex: Float,
    count: Int,
    segmentWidthPx: Float,
    baseBarWidthPx: Float,
    isRtl: Boolean = false,
): SpringUnderlineBounds {
    if (
        count <= 0 ||
        !segmentWidthPx.isFinite() || segmentWidthPx <= 0f ||
        !baseBarWidthPx.isFinite() || baseBarWidthPx <= 0f ||
        !leadingIndex.isFinite() || !trailingIndex.isFinite()
    ) {
        return SpringUnderlineBounds(0f, 0f)
    }
    val maxIndex = (count - 1).toFloat()
    val clampedLeading = leadingIndex.coerceIn(0f, maxIndex)
    val clampedTrailing = trailingIndex.coerceIn(0f, maxIndex)
    val minIndex = minOf(clampedLeading, clampedTrailing)
    val maxSpanIndex = maxOf(clampedLeading, clampedTrailing)
    val totalWidth = count * segmentWidthPx
    val halfBar = baseBarWidthPx.coerceAtMost(segmentWidthPx) * 0.5f
    val logicalStart = (minIndex * segmentWidthPx + segmentWidthPx * 0.5f - halfBar).coerceIn(0f, totalWidth)
    val logicalEnd = (maxSpanIndex * segmentWidthPx + segmentWidthPx * 0.5f + halfBar).coerceIn(logicalStart, totalWidth)
    return if (isRtl) {
        SpringUnderlineBounds(
            leftPx = (totalWidth - logicalEnd).coerceIn(0f, totalWidth),
            rightPx = (totalWidth - logicalStart).coerceIn(0f, totalWidth),
        )
    } else {
        SpringUnderlineBounds(
            leftPx = logicalStart,
            rightPx = logicalEnd,
        )
    }
}

@Composable
internal fun BoxScope.RavenSegmentedTabIndicator(
    segmentWidth: Dp,
    itemCount: Int,
    selectedIndex: Int,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val tabMotionBoost = rememberRavenMotionBoost(trigger = selectedIndex)
    val indicatorIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionReduced) snap() else spring(
            dampingRatio = 0.92f,
            stiffness = 560f,
            visibilityThreshold = 0.001f,
        ),
        label = "ravenSegmentedTabsIndicator",
    )
    val indicatorBgBrush = remember(colors.surface3, colors.surface2, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.surface3, colors.surface3))
        } else {
            Brush.verticalGradient(colors = listOf(colors.surface3, colors.surface2))
        }
    }
    val indicatorRimBrush = remember(colors.lightRimTop, colors.lightRimBottom, colors.outlineSubtle, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.outlineSubtle, colors.outlineSubtle))
        } else {
            Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.lightRimBottom))
        }
    }
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .width(segmentWidth)
            .fillMaxHeight()
            .ravenMotionFrameRate(active = tabMotionBoost, withLayer = false)
            .graphicsLayer {
                val index = if (motionReduced) selectedIndex.toFloat() else indicatorIndexState.value
                translationX = direction * segmentIndicatorTranslation(index, itemCount, size.width)
            }
            .padding(SegmentInset)
            .clip(SegmentInnerShape)
            .background(indicatorBgBrush)
            .border(0.5.dp, indicatorRimBrush, SegmentInnerShape),
    )
}
