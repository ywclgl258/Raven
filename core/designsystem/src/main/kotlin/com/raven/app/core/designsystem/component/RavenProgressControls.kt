package com.raven.app.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// -----------------------------------------------------------------------------
// Pure-Kotlin Progress Kinematics Helpers (JVM Unit-Testable)
// -----------------------------------------------------------------------------

@Immutable
internal data class RavenCircularArcState(
    val startAngleDeg: Float,
    val sweepAngleDeg: Float,
)

@Immutable
internal data class RavenLinearSegment(
    val startFraction: Float,
    val endFraction: Float,
)

private const val CIRCULAR_ROTATION_DEG_PER_SEC: Float = 270f
private const val CIRCULAR_BREATH_PERIOD_SEC: Float = 1.45f
private const val CIRCULAR_MIN_SWEEP_DEG: Float = 44f
private const val CIRCULAR_MAX_SWEEP_DEG: Float = 252f

private const val LINEAR_SWEEP_PERIOD_SEC: Float = 1.35f

/**
 * Computes deterministic start and sweep angles (in degrees) for indeterminate
 * [RavenCircularProgress] from elapsed ambient seconds. Zero `rememberInfiniteTransition`.
 */
internal fun computeCircularIndeterminateArc(elapsedSeconds: Float): RavenCircularArcState {
    if (!elapsedSeconds.isFinite()) {
        return RavenCircularArcState(startAngleDeg = -90f, sweepAngleDeg = 120f)
    }
    val safeTime = if (elapsedSeconds < 0f) 0f else elapsedSeconds
    val cyclePos = (safeTime % CIRCULAR_BREATH_PERIOD_SEC) / CIRCULAR_BREATH_PERIOD_SEC
    // Smooth harmonic expansion/contraction + continuous orbital rotation
    val wave = 0.5f - 0.5f * cos(cyclePos * 2f * PI.toFloat())
    val sweep = CIRCULAR_MIN_SWEEP_DEG + (CIRCULAR_MAX_SWEEP_DEG - CIRCULAR_MIN_SWEEP_DEG) * wave
    val phaseDrift = sin(cyclePos * 2f * PI.toFloat()) * 32f
    val start = ((safeTime * CIRCULAR_ROTATION_DEG_PER_SEC + phaseDrift - 90f) % 360f + 360f) % 360f
    return RavenCircularArcState(
        startAngleDeg = start,
        sweepAngleDeg = sweep.coerceIn(CIRCULAR_MIN_SWEEP_DEG, CIRCULAR_MAX_SWEEP_DEG),
    )
}

/**
 * Computes normalized `[startFraction, endFraction]` in `0f..1f` for indeterminate
 * [RavenLinearProgress] from elapsed ambient seconds.
 */
internal fun computeLinearIndeterminateSegment(elapsedSeconds: Float): RavenLinearSegment {
    if (!elapsedSeconds.isFinite()) {
        return RavenLinearSegment(startFraction = 0.25f, endFraction = 0.75f)
    }
    val safeTime = if (elapsedSeconds < 0f) 0f else elapsedSeconds
    val t = (safeTime % LINEAR_SWEEP_PERIOD_SEC) / LINEAR_SWEEP_PERIOD_SEC
    // Head accelerates early and slows near the right edge; tail catches up smoothly
    val head = easeOutCubic((t * 1.25f).coerceIn(0f, 1f))
    val tail = easeInOutCubic(((t - 0.22f) / 0.78f).coerceIn(0f, 1f))
    val start = tail.coerceIn(0f, 1f)
    val end = head.coerceIn(start, 1f)
    return RavenLinearSegment(startFraction = start, endFraction = end)
}

/** Clamps a determinate progress fraction safely into `0f..1f`. */
internal fun sanitizeProgressFraction(raw: Float): Float =
    if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f

private fun easeOutCubic(x: Float): Float {
    val inv = 1f - x.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) {
        4f * t * t * t
    } else {
        val f = -2f * t + 2f
        1f - (f * f * f) * 0.5f
    }
}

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
                    color = colors.inkPrimary.copy(alpha = 0.78f),
                    radius = (h * 0.36f).coerceAtLeast(1f),
                    center = tipCenter,
                )
            }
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
