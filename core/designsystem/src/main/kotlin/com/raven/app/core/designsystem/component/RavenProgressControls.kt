package com.raven.app.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_TARGET_FPS
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency

// -----------------------------------------------------------------------------
// RavenLinearProgress
// -----------------------------------------------------------------------------

private val DefaultLinearHeight = 4.dp
private val DefaultLinearMinWidth = 120.dp
private const val LINEAR_STATIC_REDUCED_TIME = 0.45f

/**
 * Determinate cinema shimmer linear progress bar: obsidian groove + Raven Crimson luminous
 * gradient beam + leading specular highlight point.
 */
@Composable
fun RavenLinearProgress(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = LocalRavenColors.current.crimson,
    trackColor: Color = LocalRavenColors.current.surface3,
    height: Dp = DefaultLinearHeight,
    showLeadingGlow: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val semanticValue = sanitizeProgressFraction(progress())

    Canvas(
        modifier = modifier
            .defaultMinSize(minWidth = DefaultLinearMinWidth)
            .height(height)
            .semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(semanticValue, 0f..1f) }
            .graphicsLayer(),
    ) {
        val fraction = sanitizeProgressFraction(progress())
        val h = size.height.coerceAtLeast(1f)
        val corner = CornerRadius(h * 0.5f, h * 0.5f)

        // 1. Recessed obsidian channel
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        if (!reduceTransparency && h >= 3.dp.toPx()) {
            drawRoundRect(
                color = colors.hairline.copy(alpha = 0.08f),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
                style = Stroke(width = 0.5.dp.toPx()),
            )
        }

        // 2. Luminous Crimson gradient beam
        drawLinearDeterminateBeam(
            color = color,
            fraction = fraction,
            isRtl = isRtl,
            h = h,
            corner = corner,
            reduceTransparency = reduceTransparency,
            showLeadingGlow = showLeadingGlow,
            inkPrimary = colors.inkPrimary,
        )
    }
}

private fun DrawScope.drawLinearDeterminateBeam(
    color: Color,
    fraction: Float,
    isRtl: Boolean,
    h: Float,
    corner: CornerRadius,
    reduceTransparency: Boolean,
    showLeadingGlow: Boolean,
    inkPrimary: Color,
) {
    if (fraction > 0.002f) {
        val fillWidth = (size.width * fraction).coerceAtLeast(h.coerceAtMost(size.width))
        val startX = if (isRtl) size.width - fillWidth else 0f
        val endX = startX + fillWidth
        val beamColors = if (isRtl) {
            listOf(color, color.copy(alpha = 0.76f))
        } else {
            listOf(color.copy(alpha = 0.76f), color)
        }
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = beamColors,
                startX = startX,
                endX = endX,
            ),
            topLeft = Offset(startX, 0f),
            size = Size(fillWidth, h),
            cornerRadius = corner,
        )

        // 3. Leading optical specular spark
        if (showLeadingGlow && fraction < 0.995f && fillWidth > h) {
            val tipX = if (isRtl) startX + h * 0.5f else endX - h * 0.5f
            val tipCenter = Offset(tipX, h * 0.5f)
            if (!reduceTransparency) {
                drawCircle(
                    color = color.copy(alpha = 0.36f),
                    radius = h * 0.95f,
                    center = tipCenter,
                )
            }
            drawCircle(
                color = inkPrimary.copy(alpha = 0.78f),
                radius = (h * 0.36f).coerceAtLeast(1f),
                center = tipCenter,
            )
        }
    }
}

/**
 * Indeterminate cinema shimmer linear progress bar powered by [rememberRavenAmbientTime]
 * (zero `rememberInfiniteTransition`, isolated `graphicsLayer`, respects `LocalMotionReduced`).
 */
@Composable
fun RavenLinearProgress(
    modifier: Modifier = Modifier,
    color: Color = LocalRavenColors.current.crimson,
    trackColor: Color = LocalRavenColors.current.surface3,
    height: Dp = DefaultLinearHeight,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ambientTime = rememberRavenAmbientTime(
        enabled = true,
        targetFps = RAVEN_AMBIENT_TARGET_FPS,
        staticTime = LINEAR_STATIC_REDUCED_TIME,
    )

    Canvas(
        modifier = modifier
            .defaultMinSize(minWidth = DefaultLinearMinWidth)
            .height(height)
            .progressSemantics()
            .graphicsLayer(),
    ) {
        val h = size.height.coerceAtLeast(1f)
        val corner = CornerRadius(h * 0.5f, h * 0.5f)

        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        if (!reduceTransparency && h >= 3.dp.toPx()) {
            drawRoundRect(
                color = colors.hairline.copy(alpha = 0.08f),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
                style = Stroke(width = 0.5.dp.toPx()),
            )
        }

        val segment = computeLinearIndeterminateSegment(ambientTime.value)
        val segSpan = (segment.endFraction - segment.startFraction).coerceAtLeast(0f)
        if (segSpan > 0.005f) {
            val rawStartX = size.width * segment.startFraction
            val rawEndX = size.width * segment.endFraction
            val startX = if (isRtl) size.width - rawEndX else rawStartX
            val width = (rawEndX - rawStartX).coerceAtLeast(h.coerceAtMost(size.width))
            val endX = (startX + width).coerceAtMost(size.width)
            val shimmerColors = if (isRtl) {
                listOf(
                    color.copy(alpha = 0.25f),
                    colors.inkPrimary.copy(alpha = 0.72f),
                    color,
                    color.copy(alpha = 0.15f),
                )
            } else {
                listOf(
                    color.copy(alpha = 0.15f),
                    color,
                    colors.inkPrimary.copy(alpha = 0.72f),
                    color.copy(alpha = 0.25f),
                )
            }
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = shimmerColors,
                    startX = startX,
                    endX = endX,
                ),
                topLeft = Offset(startX, 0f),
                size = Size((endX - startX).coerceAtLeast(1f), h),
                cornerRadius = corner,
            )
        }
    }
}
