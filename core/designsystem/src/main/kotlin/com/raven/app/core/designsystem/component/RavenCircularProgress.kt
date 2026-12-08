package com.raven.app.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_TARGET_FPS
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// -----------------------------------------------------------------------------
// RavenCircularProgress
// -----------------------------------------------------------------------------

private val DefaultCircularSize = 32.dp
private val DefaultCircularStrokeWidth = 3.dp
private const val CIRCULAR_STATIC_REDUCED_TIME = 0.42f

/**
 * Indeterminate Raven optical-aperture circular progress indicator.
 *
 * - Dual-track obsidian base ring + fading Crimson precision gradient trail with leading specular dot.
 * - Powered exclusively by [rememberRavenAmbientTime] inside an isolated `graphicsLayer` (zero
 *   `rememberInfiniteTransition`, zero parent recomposition, LTPO-friendly ~60fps ambient pacing).
 * - Freezes cleanly on a refined static arc under [com.raven.app.core.designsystem.theme.LocalMotionReduced].
 */
@Composable
fun RavenCircularProgress(
    modifier: Modifier = Modifier,
    color: Color = LocalRavenColors.current.crimson,
    trackColor: Color = LocalRavenColors.current.surface3,
    strokeWidth: Dp = DefaultCircularStrokeWidth,
    size: Dp = DefaultCircularSize,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val ambientTime = rememberRavenAmbientTime(
        enabled = true,
        targetFps = RAVEN_AMBIENT_TARGET_FPS,
        staticTime = CIRCULAR_STATIC_REDUCED_TIME,
    )

    Canvas(
        modifier = modifier
            .size(size)
            .progressSemantics()
            .graphicsLayer(),
    ) {
        val strokePx = strokeWidth.toPx().coerceIn(1f, this.size.minDimension * 0.25f)
        val diameter = (this.size.minDimension - strokePx).coerceAtLeast(1f)
        val topLeft = Offset((this.size.width - diameter) * 0.5f, (this.size.height - diameter) * 0.5f)
        val arcSize = Size(diameter, diameter)
        val radius = diameter * 0.5f

        // 1. Low-saturation Obsidian base aperture track
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        if (!reduceTransparency && diameter >= 22.dp.toPx()) {
            drawCircle(
                color = colors.hairline.copy(alpha = 0.08f),
                radius = radius + strokePx * 0.5f,
                center = center,
                style = Stroke(width = 0.5.dp.toPx()),
            )
        }

        // 2. Gradient-trail Raven Crimson optical arc (read ambientTime strictly in draw scope)
        val arc = computeCircularIndeterminateArc(ambientTime.value)
        drawCircularTrail(color = color, arc = arc, topLeft = topLeft, arcSize = arcSize, strokePx = strokePx)

        // 3. Precision luminous specular head point
        val headAngleRad = ((arc.startAngleDeg + arc.sweepAngleDeg) * PI / 180.0).toFloat()
        val headCenter = Offset(
            x = center.x + radius * cos(headAngleRad),
            y = center.y + radius * sin(headAngleRad),
        )
        if (!reduceTransparency) {
            drawCircle(
                color = color.copy(alpha = 0.28f),
                radius = strokePx * 1.15f,
                center = headCenter,
            )
        }
        drawCircle(
            color = colors.inkPrimary.copy(alpha = 0.72f),
            radius = (strokePx * 0.34f).coerceAtLeast(1f),
            center = headCenter,
        )
    }
}

private fun DrawScope.drawCircularTrail(
    color: Color,
    arc: RavenCircularArcState,
    topLeft: Offset,
    arcSize: Size,
    strokePx: Float,
) {
    val sweepFraction = (arc.sweepAngleDeg / 360f).coerceIn(0.05f, 0.92f)
    val trailBrush = Brush.sweepGradient(
        0f to color.copy(alpha = 0.04f),
        (sweepFraction * 0.45f) to color.copy(alpha = 0.55f),
        sweepFraction to color,
        1f to color.copy(alpha = 0.04f),
        center = center,
    )

    rotate(degrees = arc.startAngleDeg, pivot = center) {
        drawArc(
            brush = trailBrush,
            startAngle = 0f,
            sweepAngle = arc.sweepAngleDeg,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

/**
 * Determinate Raven optical-aperture circular progress indicator.
 * Reads [progress] inside draw scope to avoid recomposition on high-frequency updates.
 */
@Composable
fun RavenCircularProgress(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = LocalRavenColors.current.crimson,
    trackColor: Color = LocalRavenColors.current.surface3,
    strokeWidth: Dp = DefaultCircularStrokeWidth,
    size: Dp = DefaultCircularSize,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val semanticValue = sanitizeProgressFraction(progress())

    Canvas(
        modifier = modifier
            .size(size)
            .semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(semanticValue, 0f..1f) }
            .graphicsLayer(),
    ) {
        val fraction = sanitizeProgressFraction(progress())
        val strokePx = strokeWidth.toPx().coerceIn(1f, this.size.minDimension * 0.25f)
        val diameter = (this.size.minDimension - strokePx).coerceAtLeast(1f)
        val topLeft = Offset((this.size.width - diameter) * 0.5f, (this.size.height - diameter) * 0.5f)
        val arcSize = Size(diameter, diameter)
        val radius = diameter * 0.5f

        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        if (!reduceTransparency && diameter >= 22.dp.toPx()) {
            drawCircle(
                color = colors.hairline.copy(alpha = 0.08f),
                radius = radius + strokePx * 0.5f,
                center = center,
                style = Stroke(width = 0.5.dp.toPx()),
            )
        }

        if (fraction > 0.002f) {
            val sweepDeg = 360f * fraction
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (fraction < 0.995f) {
                val headAngleRad = ((-90f + sweepDeg) * PI / 180.0).toFloat()
                val headCenter = Offset(
                    x = center.x + radius * cos(headAngleRad),
                    y = center.y + radius * sin(headAngleRad),
                )
                if (!reduceTransparency) {
                    drawCircle(color = color.copy(alpha = 0.28f), radius = strokePx * 1.05f, center = headCenter)
                }
                drawCircle(color = colors.inkPrimary.copy(alpha = 0.72f), radius = (strokePx * 0.34f).coerceAtLeast(1f), center = headCenter)
            }
        }
    }
}
