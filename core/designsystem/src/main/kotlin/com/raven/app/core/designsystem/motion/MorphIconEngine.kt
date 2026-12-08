package com.raven.app.core.designsystem.motion

import kotlin.math.PI

/**
 * 图标形变引擎：重采样、配对、对齐与逐帧插值。
 */
object MorphIconEngine {
    const val DEFAULT_SAMPLES: Int = 48
    const val CORNER_ANGLE_THRESHOLD_RAD: Float = (PI / 8.0).toFloat()
    const val MIN_SCALE: Float = 1e-4f
    internal const val MAX_SCALE: Float = 1e4f
    internal const val VIEWBOX_CENTER: Float = 12f
    internal const val CURVE_STEPS: Int = 24
    internal const val EPSILON: Float = 1e-6f

    /**
     * Resamples a single [MorphStroke] to [samples] points using arc-length parameterization,
     * anchoring vertices whose tangent discontinuity exceeds `PI / 8`.
     */
    fun resampleStroke(
        stroke: MorphStroke,
        samples: Int = DEFAULT_SAMPLES,
    ): SampledStroke = MorphResample.resampleStroke(stroke, samples)

    /**
     * Resamples every stroke in [glyph] to [samples] points each.
     */
    fun resampleGlyph(
        glyph: RavenMorphGlyph,
        samples: Int = DEFAULT_SAMPLES,
    ): List<SampledStroke> = MorphResample.resampleGlyph(glyph, samples)

    /**
     * Pairs source and target sampled strokes:
     * - For `p == q`: minimum-cost optimal bijection via the Hungarian algorithm.
     * - For `p != q`: minimum-cost surjection where every stroke on both sides is covered
     *   (supporting smooth `1 -> 2` Play/Pause and `4 -> 3` Grid/List transitions).
     */
    fun pairSubpaths(
        from: List<SampledStroke>,
        to: List<SampledStroke>,
        samples: Int = DEFAULT_SAMPLES,
    ): List<Pair<SampledStroke, SampledStroke>> = MorphPairing.pairSubpaths(from, to, samples)

    /**
     * Computes optimal 2D Procrustes similarity alignment `(ca, cb, theta, sigma)` between
     * [a] and [b], searching cyclic start indices (and reverse winding) for closed paths
     * and forward/reverse orderings for open paths.
     */
    fun alignPair(
        a: SampledStroke,
        b: SampledStroke,
    ): AlignedMorphPair = MorphAlign.alignPair(a, b)

    /**
     * Builds a compiled [MorphPlan] between [from] and [to] glyphs.
     */
    fun buildPlan(
        from: RavenMorphGlyph,
        to: RavenMorphGlyph,
        samples: Int = DEFAULT_SAMPLES,
    ): MorphPlan = buildPlan(
        from = MorphResample.resampleGlyph(from, samples),
        to = MorphResample.resampleGlyph(to, samples),
        samples = samples,
    )

    /**
     * Builds a compiled [MorphPlan] from already-sampled strokes (used during mid-flight interruption).
     */
    fun buildPlan(
        from: List<SampledStroke>,
        to: List<SampledStroke>,
        samples: Int = DEFAULT_SAMPLES,
    ): MorphPlan {
        val paired = MorphPairing.pairSubpaths(from, to, samples)
        return MorphPlan(pairs = paired.map { (src, dst) -> MorphAlign.alignPair(src, dst) })
    }

    /**
     * Zero-allocation polar interpolation with progress clamped to the exact `[0, 1]` shape endpoints:
     * `P(t) = c(t) + exp(lnSigma * t) * R(theta * t) * ((1 - t) * aC + t * bT)`
     * written directly into [outPts]. Spring overshoot therefore never interpolates past either endpoint.
     */
    fun interpPolar(
        pair: AlignedMorphPair,
        t: Float,
        outPts: FloatArray,
    ) = MorphAlign.interpPolar(pair, t, outPts)

    /**
     * Interpolates every pair in [plan] into preallocated [outBuffers].
     */
    fun interpolatePlan(
        plan: MorphPlan,
        t: Float,
        outBuffers: List<FloatArray>,
    ) = MorphAlign.interpolatePlan(plan, t, outBuffers)

    /**
     * Snapshots current in-flight [outBuffers] into a [List] of [SampledStroke]s for seamless
     * mid-flight interruption without visual popping.
     */
    fun snapshotBuffers(
        plan: MorphPlan,
        outBuffers: List<FloatArray>,
        t: Float,
    ): List<SampledStroke> = MorphAlign.snapshotBuffers(plan, outBuffers, t)
}
