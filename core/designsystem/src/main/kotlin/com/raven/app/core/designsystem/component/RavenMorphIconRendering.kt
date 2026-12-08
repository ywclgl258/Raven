package com.raven.app.core.designsystem.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.min

internal fun DrawScope.drawRavenMorph(
    runtime: MorphIconRuntimeState,
    strokePx: Float,
    tint: Color,
) {
    // Observe frameTick strictly inside draw scope to avoid recomposition during morphing.
    @Suppress("UNUSED_VARIABLE")
    val tick = runtime.frameTick

    val viewBoxScale = min(size.width, size.height) / 24f
    val offsetX = (size.width - 24f * viewBoxScale) * 0.5f
    val offsetY = (size.height - 24f * viewBoxScale) * 0.5f

    val plan = runtime.plan
    val t = runtime.spring.value.coerceIn(0f, 1f)
    val resolvedTint = runtime.targetTint?.let { currentTarget ->
        boundedMorphTint(runtime.startTint, currentTarget, t)
    } ?: tint
    val pairCount = plan.pairs.size

    for (i in 0 until pairCount) {
        val pair = plan.pairs[i]
        val pts = runtime.buffers[i]
        val pointCount = min(pair.sampleCount, pts.size / 2)
        if (pointCount < 2) continue

        val path = runtime.paths[i]
        path.rewind()
        path.moveTo(
            pts[0] * viewBoxScale + offsetX,
            pts[1] * viewBoxScale + offsetY,
        )
        for (k in 1 until pointCount) {
            val idx = k * 2
            path.lineTo(
                pts[idx] * viewBoxScale + offsetX,
                pts[idx + 1] * viewBoxScale + offsetY,
            )
        }
        val closed = if (t < 0.5f) pair.fromClosed else pair.toClosed
        if (closed) {
            path.close()
        }

        val fillAlpha = when {
            pair.fromFill && pair.toFill -> 1f
            !pair.fromFill && !pair.toFill -> 0f
            pair.toFill -> t
            else -> 1f - t
        }.coerceIn(0f, 1f)

        val strokeAlpha = (1f - fillAlpha).coerceIn(0f, 1f)

        if (fillAlpha > 0.01f) {
            drawPath(
                path = path,
                color = resolvedTint.copy(alpha = resolvedTint.alpha * fillAlpha),
                style = Fill,
            )
        }
        if (strokeAlpha > 0.01f) {
            drawPath(
                path = path,
                color = resolvedTint.copy(alpha = resolvedTint.alpha * strokeAlpha),
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}
