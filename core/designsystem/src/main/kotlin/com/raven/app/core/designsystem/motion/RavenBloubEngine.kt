package com.raven.app.core.designsystem.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Fixed radial sample count around every [BloubSilhouette] contour. */
const val PROFILE_SAMPLES: Int = 64

/** Bounded peak scale applied to [RavenPopBadge] when unread/item counts increase. */
const val NOTIF_POP_SCALE: Float = 1.08f

private const val TWO_PI: Float = (2.0 * PI).toFloat()

/**
 * Semantic presence moods for [RavenBloubPresence] and [RavenBloubLoadingIndicator].
 */
enum class BloubMood {
    IDLE,
    ORBIT,
    SEARCHING,
    EMPTY,
    ERROR,
    SUCCESS,
}

/**
 * Radial silhouette descriptor sampled at [PROFILE_SAMPLES] uniform polar angles with affine
 * transform parameters ([rot], [cx], [cy], [sx], [sy]).
 */
class BloubSilhouette(
    val radii: FloatArray = FloatArray(PROFILE_SAMPLES) { 1f },
    var rot: Float = 0f,
    var cx: Float = 0f,
    var cy: Float = 0f,
    var sx: Float = 1f,
    var sy: Float = 1f,
) {
    /** Copies all radial samples and transform parameters from [other] without allocation. */
    fun copyFrom(other: BloubSilhouette): BloubSilhouette {
        val count = minOf(radii.size, other.radii.size)
        for (i in 0 until count) {
            radii[i] = sanitizeFinite(other.radii[i], 1f)
        }
        for (i in count until radii.size) {
            radii[i] = 1f
        }
        rot = sanitizeFinite(other.rot, 0f)
        cx = sanitizeFinite(other.cx, 0f)
        cy = sanitizeFinite(other.cy, 0f)
        sx = sanitizeFinite(other.sx, 1f)
        sy = sanitizeFinite(other.sy, 1f)
        return this
    }
}

/**
 * Precomputed smooth radial silhouettes aligned to Raven's HarmonyOS Dark × HarmonyOS Brand visual tone.
 */
object BloubSilhouettes {
    val Squircle: BloubSilhouette = buildSuperellipse(
        exponent = 3.2f,
        baseRadius = 0.90f,
    )

    val SoftBlob: BloubSilhouette = buildHarmonicBlob(
        baseRadius = 0.88f,
        amp2 = 0.045f,
        amp3 = 0.065f,
        amp4 = 0.020f,
        phase = 0.45f,
        sx = 1.02f,
        sy = 0.98f,
    )

    val DropletPetal: BloubSilhouette = buildDropletPetal()

    val AlertDiamondSquircle: BloubSilhouette = buildSuperellipse(
        exponent = 1.48f,
        baseRadius = 0.92f,
        rot = 0.14f,
        sx = 1.04f,
        sy = 0.96f,
    )

    val CompactCore: BloubSilhouette = buildSuperellipse(
        exponent = 2.4f,
        baseRadius = 0.68f,
    )

    val CuriousEmpty: BloubSilhouette = buildHarmonicBlob(
        baseRadius = 0.86f,
        amp2 = 0.03f,
        amp3 = 0.035f,
        amp4 = 0.04f,
        phase = 1.1f,
        cy = -0.02f,
        sx = 0.96f,
        sy = 1.04f,
    )

    /** Returns the canonical resting silhouette for a given [BloubMood]. */
    fun forMood(mood: BloubMood): BloubSilhouette = when (mood) {
        BloubMood.IDLE -> Squircle
        BloubMood.ORBIT -> CompactCore
        BloubMood.SEARCHING -> SoftBlob
        BloubMood.EMPTY -> CuriousEmpty
        BloubMood.ERROR -> AlertDiamondSquircle
        BloubMood.SUCCESS -> DropletPetal
    }

    private fun buildSuperellipse(
        exponent: Float,
        baseRadius: Float,
        rot: Float = 0f,
        cx: Float = 0f,
        cy: Float = 0f,
        sx: Float = 1f,
        sy: Float = 1f,
    ): BloubSilhouette {
        val radii = FloatArray(PROFILE_SAMPLES)
        val invExp = 1f / exponent
        for (i in 0 until PROFILE_SAMPLES) {
            val theta = TWO_PI * i / PROFILE_SAMPLES
            val c = abs(cos(theta)).pow(exponent)
            val s = abs(sin(theta)).pow(exponent)
            val superR = (c + s).coerceAtLeast(1e-4f).pow(-invExp)
            radii[i] = baseRadius * superR
        }
        return BloubSilhouette(
            radii = radii,
            rot = rot,
            cx = cx,
            cy = cy,
            sx = sx,
            sy = sy,
        )
    }

    private fun buildHarmonicBlob(
        baseRadius: Float,
        amp2: Float,
        amp3: Float,
        amp4: Float,
        phase: Float,
        rot: Float = 0f,
        cx: Float = 0f,
        cy: Float = 0f,
        sx: Float = 1f,
        sy: Float = 1f,
    ): BloubSilhouette {
        val radii = FloatArray(PROFILE_SAMPLES)
        for (i in 0 until PROFILE_SAMPLES) {
            val theta = TWO_PI * i / PROFILE_SAMPLES
            radii[i] = baseRadius +
                amp2 * cos(2f * theta - phase) +
                amp3 * sin(3f * theta + phase * 0.7f) +
                amp4 * cos(4f * theta)
        }
        return BloubSilhouette(
            radii = radii,
            rot = rot,
            cx = cx,
            cy = cy,
            sx = sx,
            sy = sy,
        )
    }

    private fun buildDropletPetal(): BloubSilhouette {
        val radii = FloatArray(PROFILE_SAMPLES)
        for (i in 0 until PROFILE_SAMPLES) {
            val theta = TWO_PI * i / PROFILE_SAMPLES
            // Gentle upward-pointing rounded petal / droplet curve
            val upward = -sin(theta)
            radii[i] = 0.87f +
                0.08f * upward +
                0.045f * cos(2f * theta) +
                0.03f * cos(3f * theta - 0.5f)
        }
        return BloubSilhouette(
            radii = radii,
            rot = 0f,
            cx = 0f,
            cy = -0.03f,
            sx = 1.04f,
            sy = 0.97f,
        )
    }
}

internal fun sanitizeFinite(value: Float, fallback: Float): Float =
    if (value.isFinite()) value else fallback
