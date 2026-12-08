package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val BURST_DURATION_MS: Int = 380
private const val BURST_SPARK_COUNT: Int = 7

internal fun ravenBurstSparkEnvelope(progress: Float): Float {
    if (!progress.isFinite()) return 0f
    return sin(progress.coerceIn(0f, 1f) * PI.toFloat()).coerceIn(0f, 1f)
}

internal fun ravenBurstSparkScale(index: Int): Float {
    val slot = ((index * 2) % 3 + 3) % 3
    return 0.88f + slot * 0.12f
}

internal fun shouldRestartBurst(isRunning: Boolean, progress: Float): Boolean =
    !isRunning || !progress.isFinite() || progress <= 0f || progress >= 1f

/**
 * Zero-recomposition `ModifierNodeElement` that fires a crisp 380ms radial hairline halo and
 * gently varied spiral micro-sparks whenever [trigger] transitions to a truthy or incremented
 * active state. Retriggers coalesce with the visible burst instead of snapping it back to zero.
 *
 * No-ops on initial composition and whenever [LocalMotionReduced] is true. Resolves
 * [Color.Unspecified] via `currentValueOf(LocalRavenColors).crimson`.
 */
fun Modifier.ravenBurstFeedback(
    trigger: Any?,
    burstColor: Color = Color.Unspecified,
    enabled: Boolean = true,
): Modifier = this then RavenBurstFeedbackElement(
    trigger = trigger,
    burstColor = burstColor,
    enabled = enabled,
)

private data class RavenBurstFeedbackElement(
    val trigger: Any?,
    val burstColor: Color,
    val enabled: Boolean,
) : ModifierNodeElement<RavenBurstFeedbackNode>() {
    override fun create(): RavenBurstFeedbackNode = RavenBurstFeedbackNode(
        initialTrigger = trigger,
        burstColor = burstColor,
        enabled = enabled,
    )

    override fun update(node: RavenBurstFeedbackNode) {
        node.updateParams(
            newTrigger = trigger,
            newBurstColor = burstColor,
            newEnabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenBurstFeedback"
        properties["trigger"] = trigger
        properties["burstColor"] = burstColor
        properties["enabled"] = enabled
    }
}

private class RavenBurstFeedbackNode(
    initialTrigger: Any?,
    private var burstColor: Color,
    private var enabled: Boolean,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var lastTrigger: Any? = initialTrigger
    private val burstProgress = Animatable(0f)
    private var burstJob: Job? = null

    override val shouldAutoInvalidate: Boolean get() = false

    override fun onDetach() {
        burstJob?.cancel()
    }

    fun updateParams(
        newTrigger: Any?,
        newBurstColor: Color,
        newEnabled: Boolean,
    ) {
        val prev = lastTrigger
        lastTrigger = newTrigger
        val visualChanged = burstColor != newBurstColor || enabled != newEnabled
        burstColor = newBurstColor
        enabled = newEnabled

        if (!enabled) {
            burstJob?.cancel()
            if (isAttached) {
                burstJob = coroutineScope.launch {
                    burstProgress.snapTo(0f)
                }
            }
            invalidateDraw()
            return
        }

        if (shouldFireBurst(previous = prev, current = newTrigger)) {
            fireBurst()
        } else if (visualChanged) {
            invalidateDraw()
        }
    }

    private fun fireBurst() {
        if (!isAttached || !enabled) return
        if (!shouldRestartBurst(burstJob?.isActive == true, burstProgress.value)) return
        if (currentValueOf(LocalMotionReduced)) {
            burstJob?.cancel()
            burstJob = coroutineScope.launch {
                burstProgress.snapTo(0f)
            }
            return
        }
        burstJob?.cancel()
        burstJob = coroutineScope.launch {
            burstProgress.snapTo(0.001f)
            burstProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = BURST_DURATION_MS,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
            burstProgress.snapTo(0f)
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val progress = burstProgress.value
        if (!enabled || currentValueOf(LocalMotionReduced) || progress <= 0f || progress >= 1f || size.minDimension <= 0f) return

        val resolvedColor = if (burstColor == Color.Unspecified) {
            currentValueOf(LocalRavenColors).crimson
        } else {
            burstColor
        }
        val baseRadius = size.minDimension * 0.5f
        val haloRadius = baseRadius * (0.55f + 0.95f * progress)
        val haloAlpha = ((1f - progress) * 0.65f).coerceIn(0f, 1f)

        drawCircle(
            color = resolvedColor.copy(alpha = haloAlpha),
            radius = haloRadius,
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )

        val sparkEnvelope = ravenBurstSparkEnvelope(progress)
        val sparkRadius = (1.1.dp.toPx() * (0.6f + 0.5f * sparkEnvelope)).coerceAtLeast(1f)
        val sparkAlpha = (sparkEnvelope * 0.90f).coerceIn(0f, 1f)
        val twoPi = (2.0 * PI).toFloat()

        for (i in 0 until BURST_SPARK_COUNT) {
            val baseAngle = twoPi * i / BURST_SPARK_COUNT
            val spiralAngle = baseAngle + progress * 0.72f
            val distanceScale = 0.96f + (i % 3) * 0.04f
            val dist = baseRadius * (0.48f + 1.12f * progress) * distanceScale
            drawCircle(
                color = resolvedColor.copy(alpha = sparkAlpha),
                radius = sparkRadius * ravenBurstSparkScale(i),
                center = Offset(
                    x = center.x + dist * cos(spiralAngle),
                    y = center.y + dist * sin(spiralAngle),
                ),
            )
        }
    }
}

private fun shouldFireBurst(previous: Any?, current: Any?): Boolean {
    if (previous == current || current == null) return false
    return when (current) {
        is Boolean -> current
        is Number -> {
            val currVal = current.toDouble()
            if (!currVal.isFinite()) {
                false
            } else if (previous is Number && previous.toDouble().isFinite()) {
                currVal > previous.toDouble()
            } else {
                currVal > 0.0
            }
        }
        else -> true
    }
}
