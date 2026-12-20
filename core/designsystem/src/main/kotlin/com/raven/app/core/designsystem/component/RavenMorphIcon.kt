package com.raven.app.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphIconEngine
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphGlyph
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced

/**
 * Renders a stroke-based [RavenMorphGlyph] inside a canonical `24x24` viewBox and smoothly
 * morphs between glyph transitions via Procrustes polar interpolation and an interruptible
 * semi-implicit Euler spring.
 *
 * - Runs a `withFrameNanos` loop ONLY while the spring is active (zero idle GPU/CPU cost).
 * - Snapshots in-flight geometry and preserves clamped spring velocity when [glyph] changes mid-morph.
 * - When [targetTint] is supplied, shape and Compose perceptual color interpolation share one
 *   bounded progress; spring overshoot never crosses either visual endpoint.
 * - Clips to the icon bounds and snaps immediately with zero frame loops when [LocalMotionReduced] is `true`.
 */
@Composable
fun RavenMorphIcon(
    glyph: RavenMorphGlyph,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.dp,
    springPreset: MorphSpringPreset = MorphSpringPreset.SNAPPY,
    contentDescription: String? = null,
    targetTint: Color? = null,
) {
    val motionReduced = LocalMotionReduced.current
    val runtime = remember { MorphIconRuntimeState(glyph, springPreset, tint, targetTint) }

    MorphIconMorphEffect(
        runtime = runtime,
        glyph = glyph,
        tint = tint,
        targetTint = targetTint,
        motionReduced = motionReduced,
        springPreset = springPreset,
    )

    val semanticsModifier = if (!contentDescription.isNullOrBlank()) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            this.role = Role.Image
        }
    } else {
        Modifier
    }

    MorphIconCanvas(
        runtime = runtime,
        strokeWidth = strokeWidth,
        tint = tint,
        modifier = modifier
            .size(size)
            .ravenMotionFrameRate(active = runtime.morphing)
            .clipToBounds()
            .then(semanticsModifier),
    )
}

@Composable
private fun MorphIconMorphEffect(
    runtime: MorphIconRuntimeState,
    glyph: RavenMorphGlyph,
    tint: Color,
    targetTint: Color?,
    motionReduced: Boolean,
    springPreset: MorphSpringPreset,
) {
    LaunchedEffect(glyph, targetTint, motionReduced, springPreset) {
        runtime.spring.preset = springPreset
        val glyphChanged = runtime.targetGlyph != glyph
        val tintChanged = runtime.targetTint != targetTint
        val visualChanged = glyphChanged || tintChanged
        if (motionReduced) {
            if (visualChanged || runtime.spring.isRunning) {
                val staticPlan = GlyphGeometryCache.get(glyph).restingPlan
                runtime.ensureCapacity(staticPlan)
                runtime.plan = staticPlan
                runtime.targetGlyph = glyph
                runtime.startTint = tint
                runtime.targetTint = targetTint
                runtime.spring.snapTo(1f)
                MorphIconEngine.interpolatePlan(staticPlan, 1f, runtime.buffers)
                runtime.frameTick += 1f
            }
            return@LaunchedEffect
        }

        if (visualChanged) {
            val currentT = runtime.spring.value
            val currentTint = runtime.targetTint?.let { currentTarget ->
                boundedMorphTint(runtime.startTint, currentTarget, currentT)
            } ?: tint
            val currentSnapshot = MorphIconEngine.snapshotBuffers(runtime.plan, runtime.buffers, currentT)
            val targetSampled = GlyphGeometryCache.get(glyph).strokes
            val nextPlan = MorphIconEngine.buildPlan(currentSnapshot, targetSampled)
            runtime.ensureCapacity(nextPlan)
            runtime.plan = nextPlan
            runtime.targetGlyph = glyph
            runtime.startTint = currentTint
            runtime.targetTint = targetTint
            runtime.spring.start(fromValue = 0f, toValue = 1f, preserveVelocity = true)
            MorphIconEngine.interpolatePlan(nextPlan, 0f, runtime.buffers)
            runtime.frameTick += 1f
        }

        if (runtime.spring.isRunning) {
            runtime.morphing = true
            try {
                var lastNanos = withFrameNanos { it }
                while (runtime.spring.isRunning) {
                    val nowNanos = withFrameNanos { it }
                    val dt = (((nowNanos - lastNanos).coerceAtLeast(0L)) / 1_000_000_000f)
                        .coerceAtMost(MAX_MORPH_FRAME_STEP_SECONDS)
                    lastNanos = nowNanos
                    runtime.spring.step(dt)
                    MorphIconEngine.interpolatePlan(runtime.plan, runtime.spring.value, runtime.buffers)
                    runtime.frameTick += 1f
                }
            } finally {
                runtime.morphing = false
            }
        }
    }
}

@Composable
private fun MorphIconCanvas(
    runtime: MorphIconRuntimeState,
    strokeWidth: Dp,
    tint: Color,
    modifier: Modifier,
) {
    Canvas(modifier = modifier) {
        drawRavenMorph(runtime = runtime, strokePx = strokeWidth.toPx(), tint = tint)
    }
}

private const val MAX_MORPH_FRAME_STEP_SECONDS: Float = 1f / 60f
