package com.raven.app.core.designsystem.motion

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TWO_PI: Float = (2.0 * PI).toFloat()
private const val PI_F: Float = PI.toFloat()

/**
 * Single particle emitted along a spiral vortex path for [BloubMood.SEARCHING] or burst effects.
 */
data class BloubSpiralParticle(
    val x: Float,
    val y: Float,
    val radius: Float,
    val alpha: Float,
    val life: Float,
    val index: Int,
)

/**
 * Computes [count] spiral vortex particles around `(0, 0)` scaled by [scale] at time [t].
 * Every particle has `life` in `[0f, 1f)` and `alpha` in `[0f, 1f]`.
 */
fun computeSpiralParticles(
    t: Float,
    scale: Float = 1f,
    count: Int = 10,
): List<BloubSpiralParticle> {
    if (!scale.isFinite() || scale <= 0f || count <= 0) return emptyList()
    val safeT = if (t.isFinite()) t else 0f
    val particles = ArrayList<BloubSpiralParticle>(count)

    for (i in 0 until count) {
        val rawLife = (safeT * 0.62f + i.toFloat() / count) % 1f
        val life = (if (rawLife < 0f) rawLife + 1f else rawLife).coerceIn(0f, 0.9999f)
        val r = (1.38f - 0.94f * life) * scale
        val angle = i * (TWO_PI / count) * 1.5f + life * 4.2f + safeT * 1.35f
        val envelope = sin(life * PI_F).coerceIn(0f, 1f)
        val radius = (0.022f + 0.032f * envelope) * scale
        val alpha = (envelope * 0.85f).coerceIn(0f, 1f)

        particles.add(
            BloubSpiralParticle(
                x = r * cos(angle),
                y = r * sin(angle),
                radius = radius,
                alpha = alpha,
                life = life,
                index = i,
            ),
        )
    }
    return particles
}
