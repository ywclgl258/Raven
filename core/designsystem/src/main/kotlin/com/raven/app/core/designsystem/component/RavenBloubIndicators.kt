package com.raven.app.core.designsystem.component

import com.raven.app.core.designsystem.theme.RavenMotion
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.motion.BloubSilhouettes
import com.raven.app.core.designsystem.motion.PROFILE_SAMPLES
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.ambientPingPong
import com.raven.app.core.designsystem.motion.computeOrbitArcs
import com.raven.app.core.designsystem.motion.projectSilhouettePoints
import com.raven.app.core.designsystem.motion.runAmbientFrameLoop
import com.raven.app.core.designsystem.motion.writeCatmullRomClosedPath
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors

private const val BRAND_DOT_HALF_PERIOD_SEC = 2.2f

/**
 * Compact `ORBIT` loading indicator with HarmonyOS Dark core and 3D depth-sorted HarmonyOS Brand
 * orbital rings for player buffering and async loading states.
 */
@Composable
fun RavenBloubLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    accentColor: Color = LocalRavenColors.current.crimson,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resolvedAccent = if (accentColor == Color.Unspecified) colors.crimson else accentColor
    val frameTimeSec = remember { mutableFloatStateOf(STATIC_TIME_SEC) }
    val pointsBuffer = remember { FloatArray(PROFILE_SAMPLES * 2) }
    val bodyPath = remember { Path() }
    val arcPath = remember { Path() }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(motionReduced, lifecycleOwner) {
        if (motionReduced) {
            frameTimeSec.floatValue = STATIC_TIME_SEC
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            runAmbientFrameLoop { dt -> frameTimeSec.floatValue += dt }
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer()
            .drawBloubLoading(colors, resolvedAccent, motionReduced, frameTimeSec, pointsBuffer, bodyPath, arcPath),
    )
}

private fun Modifier.drawBloubLoading(
    colors: RavenExtendedColors,
    resolvedAccent: Color,
    motionReduced: Boolean,
    frameTimeSec: FloatState,
    pointsBuffer: FloatArray,
    bodyPath: Path,
    arcPath: Path,
): Modifier = drawWithCache {
    val centerX = this.size.width * 0.5f
    val centerY = this.size.height * 0.5f
    val baseRadius = this.size.minDimension * 0.34f
    val haloBrush = Brush.radialGradient(
        colors = listOf(
            resolvedAccent.copy(alpha = 0.18f),
            Color.Transparent,
        ),
        center = Offset(centerX, centerY),
        radius = baseRadius * 1.7f,
    )
    val bodyFillBrush = Brush.radialGradient(
        colors = listOf(colors.surface3, colors.surface1),
        center = Offset(centerX - baseRadius * 0.2f, centerY - baseRadius * 0.2f),
        radius = baseRadius * 1.2f,
    )
    val bodyRimBrush = Brush.verticalGradient(
        colors = listOf(colors.lightRimTop, colors.hairline),
        startY = centerY - baseRadius * 0.7f,
        endY = centerY + baseRadius * 0.7f,
    )
    val bodyStroke = Stroke(width = 0.9.dp.toPx())
    val orbitStrokePx = 1.4.dp.toPx()

    onDrawBehind {
        val t = if (motionReduced) STATIC_TIME_SEC else frameTimeSec.floatValue
        val arcs = computeOrbitArcs(t = t, scale = baseRadius)

        drawCircle(
            brush = haloBrush,
            center = Offset(centerX, centerY),
            radius = baseRadius * 1.7f,
        )

        for (arc in arcs) {
            if (!arc.isFront) {
                drawOrbitArc(
                    arc = arc,
                    centerX = centerX,
                    centerY = centerY,
                    primaryColor = resolvedAccent,
                    secondaryColor = colors.lightRimTop,
                    baseStrokePx = orbitStrokePx,
                    arcPath = arcPath,
                )
            }
        }

        val count = projectSilhouettePoints(
            silhouette = BloubSilhouettes.CompactCore,
            centerX = centerX,
            centerY = centerY,
            baseRadius = baseRadius,
            outPoints = pointsBuffer,
        )
        if (count >= 3) {
            writeCatmullRomClosedPath(pointsBuffer, count, bodyPath)
            drawPath(path = bodyPath, brush = bodyFillBrush)
            drawPath(path = bodyPath, brush = bodyRimBrush, style = bodyStroke)
        }

        for (arc in arcs) {
            if (arc.isFront) {
                drawOrbitArc(
                    arc = arc,
                    centerX = centerX,
                    centerY = centerY,
                    primaryColor = resolvedAccent,
                    secondaryColor = colors.inkPrimary,
                    baseStrokePx = orbitStrokePx,
                    arcPath = arcPath,
                )
            }
        }
    }
}

/**
 * Subtle breathing crimson pulse dot for active status strips and brand accents.
 * Renders a crisp static dot with zero frame loops when [LocalMotionReduced] is true.
 */
@Composable
fun RavenLivingBrandDot(
    modifier: Modifier = Modifier,
    size: Dp = 6.dp,
    color: Color = LocalRavenColors.current.crimson,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val resolvedColor = if (color == Color.Unspecified) colors.crimson else color

    val lifecycleOwner = LocalLifecycleOwner.current
    val pulsePhase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motionReduced, lifecycleOwner) {
        if (motionReduced) {
            pulsePhase.floatValue = 0f
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var elapsed = 0f
            // A few-dp dot breathing over 2.2s reads identically at 30fps; no reason to wake 120Hz.
            runAmbientFrameLoop(targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS) { dt ->
                elapsed = (elapsed + dt) % (BRAND_DOT_HALF_PERIOD_SEC * 2f)
                pulsePhase.floatValue = ambientPingPong(
                    elapsedSeconds = elapsed,
                    halfPeriodSeconds = BRAND_DOT_HALF_PERIOD_SEC,
                    easing = RavenMotion.FluidEaseOut::transform,
                )
            }
        }
    }

    Canvas(modifier = modifier.size(size).graphicsLayer()) {
        val phase = if (motionReduced) 0f else pulsePhase.floatValue
        val coreRadius = (this.size.minDimension * 0.5f) * (1f + phase * 0.08f)
        val haloRadius = coreRadius * (1.7f + phase * 0.5f)
        val haloAlpha = if (motionReduced) 0.14f else (0.10f + phase * 0.12f).coerceAtMost(MAX_HALO_ALPHA)

        drawCircle(
            color = resolvedColor.copy(alpha = haloAlpha),
            radius = haloRadius,
            center = center,
        )
        drawCircle(
            color = resolvedColor,
            radius = coreRadius,
            center = center,
        )
    }
}
