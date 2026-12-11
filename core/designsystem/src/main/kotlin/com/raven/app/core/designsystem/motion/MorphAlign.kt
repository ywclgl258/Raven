package com.raven.app.core.designsystem.motion

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal object MorphAlign {
    /**
     * Computes optimal 2D Procrustes similarity alignment `(ca, cb, theta, sigma)` between
     * [a] and [b], searching cyclic start indices (and reverse winding) for closed paths
     * and forward/reverse orderings for open paths.
     */
    internal fun alignPair(
        a: SampledStroke,
        b: SampledStroke,
    ): AlignedMorphPair {
        val n = min(a.sampleCount, b.sampleCount).coerceAtLeast(1)
        val aPts = normalizeSampleCount(a, n)
        val bPts = normalizeSampleCount(b, n)

        val (caX, caY) = MorphPairing.computeCentroid(aPts)
        val (cbX, cbY) = MorphPairing.computeCentroid(bPts)

        val aC = FloatArray(n * 2)
        val bC = FloatArray(n * 2)
        var normASq = 0.0
        var normBSq = 0.0
        for (i in 0 until n) {
            val ix = i * 2
            val ax = aPts[ix] - caX
            val ay = aPts[ix + 1] - caY
            val bx = bPts[ix] - cbX
            val by = bPts[ix + 1] - cbY
            aC[ix] = ax
            aC[ix + 1] = ay
            bC[ix] = bx
            bC[ix + 1] = by
            normASq += ax * ax + ay * ay
            normBSq += bx * bx + by * by
        }

        if (normASq < 1e-8 || normBSq < 1e-8) {
            return AlignedMorphPair(
                sampleCount = n,
                curve = MorphCurveParams(
                    caX = caX,
                    caY = caY,
                    cbX = cbX,
                    cbY = cbY,
                    theta = 0f,
                    lnSigma = 0f,
                ),
                aC = aC,
                bT = bC,
                fromClosed = a.closed,
                toClosed = b.closed,
                fromFill = a.fill,
                toFill = b.fill,
            )
        }

        val sigma = sqrt(normBSq / normASq).toFloat().coerceIn(MorphIconEngine.MIN_SCALE, MorphIconEngine.MAX_SCALE)
        val lnSigma = ln(sigma)

        var bestScore = -1.0
        var bestTheta = 0f
        var bestShift = 0
        var bestReversed = false

        val closedSearch = a.closed && b.closed
        val shiftLimit = if (closedSearch) n else 1

        for (rev in 0..1) {
            val reversed = rev == 1
            for (shift in 0 until shiftLimit) {
                var dotSum = 0.0
                var crossSum = 0.0
                for (i in 0 until n) {
                    val bIdx = if (reversed) {
                        ((n - 1 - i + shift) % n) * 2
                    } else {
                        ((i + shift) % n) * 2
                    }
                    val ax = aC[i * 2].toDouble()
                    val ay = aC[i * 2 + 1].toDouble()
                    val bx = bC[bIdx].toDouble()
                    val by = bC[bIdx + 1].toDouble()
                    dotSum += ax * bx + ay * by
                    crossSum += ax * by - ay * bx
                }
                val score = hypot(dotSum, crossSum)
                val theta = atan2(crossSum, dotSum).toFloat()
                val tieEps = 1e-5 * max(1.0, bestScore)
                val better = score > bestScore + tieEps ||
                    (abs(score - bestScore) <= tieEps && abs(theta) < abs(bestTheta) - 1e-4f)
                if (better) {
                    bestScore = score
                    bestTheta = theta
                    bestShift = shift
                    bestReversed = reversed
                }
            }
        }

        val invSigma = 1f / sigma
        val cosNeg = cos(-bestTheta)
        val sinNeg = sin(-bestTheta)
        val bT = FloatArray(n * 2)
        for (i in 0 until n) {
            val bIdx = if (bestReversed) {
                ((n - 1 - i + bestShift) % n) * 2
            } else {
                ((i + bestShift) % n) * 2
            }
            val bx = bC[bIdx]
            val by = bC[bIdx + 1]
            bT[i * 2] = invSigma * (cosNeg * bx - sinNeg * by)
            bT[i * 2 + 1] = invSigma * (sinNeg * bx + cosNeg * by)
        }

        return AlignedMorphPair(
            sampleCount = n,
            curve = MorphCurveParams(
                caX = caX,
                caY = caY,
                cbX = cbX,
                cbY = cbY,
                theta = bestTheta,
                lnSigma = lnSigma,
            ),
            aC = aC,
            bT = bT,
            fromClosed = a.closed,
            toClosed = b.closed,
            fromFill = a.fill,
            toFill = b.fill,
        )
    }

    /**
     * Zero-allocation polar interpolation with progress clamped to the exact `[0, 1]` shape endpoints:
     * `P(t) = c(t) + exp(lnSigma * t) * R(theta * t) * ((1 - t) * aC + t * bT)`
     * written directly into [outPts]. Spring overshoot therefore never interpolates past either endpoint.
     */
    internal fun interpPolar(
        pair: AlignedMorphPair,
        t: Float,
        outPts: FloatArray,
    ) {
        val safeT = if (t.isFinite()) t.coerceIn(0f, 1f) else 1f
        val cx = pair.caX + (pair.cbX - pair.caX) * safeT
        val cy = pair.caY + (pair.cbY - pair.caY) * safeT
        val scale = exp(pair.lnSigma * safeT)
        val angle = pair.theta * safeT
        val cosA = cos(angle)
        val sinA = sin(angle)
        val oneMinusT = 1f - safeT

        val aC = pair.aC
        val bT = pair.bT
        val limit = min(min(pair.sampleCount * 2, outPts.size), min(aC.size, bT.size))
        var i = 0
        while (i + 1 < limit) {
            val lx = oneMinusT * aC[i] + safeT * bT[i]
            val ly = oneMinusT * aC[i + 1] + safeT * bT[i + 1]
            outPts[i] = cx + scale * (cosA * lx - sinA * ly)
            outPts[i + 1] = cy + scale * (sinA * lx + cosA * ly)
            i += 2
        }
    }

    /**
     * Interpolates every pair in [plan] into preallocated [outBuffers].
     */
    internal fun interpolatePlan(
        plan: MorphPlan,
        t: Float,
        outBuffers: List<FloatArray>,
    ) {
        val count = min(plan.pairs.size, outBuffers.size)
        for (i in 0 until count) {
            interpPolar(plan.pairs[i], t, outBuffers[i])
        }
    }

    /**
     * Snapshots current in-flight [outBuffers] into a [List] of [SampledStroke]s for seamless
     * mid-flight interruption without visual popping.
     */
    internal fun snapshotBuffers(
        plan: MorphPlan,
        outBuffers: List<FloatArray>,
        t: Float,
    ): List<SampledStroke> {
        val safeT = if (t.isFinite()) t.coerceIn(0f, 1f) else 1f
        val count = min(plan.pairs.size, outBuffers.size)
        return List(count) { i ->
            val pair = plan.pairs[i]
            val closed = if (safeT < 0.5f) pair.fromClosed else pair.toClosed
            val fill = if (safeT < 0.5f) pair.fromFill else pair.toFill
            SampledStroke(
                pts = outBuffers[i].copyOf(),
                closed = closed,
                fill = fill,
            )
        }
    }

    private fun normalizeSampleCount(stroke: SampledStroke, targetCount: Int): FloatArray {
        if (stroke.sampleCount == targetCount) return stroke.pts
        if (stroke.sampleCount == 0) return FloatArray(targetCount * 2) { MorphIconEngine.VIEWBOX_CENTER }
        val out = FloatArray(targetCount * 2)
        val srcMax = stroke.sampleCount - 1
        for (i in 0 until targetCount) {
            val frac = if (targetCount > 1) i.toFloat() / (targetCount - 1) else 0f
            val srcPos = frac * srcMax
            val idx0 = srcPos.toInt().coerceIn(0, srcMax)
            val idx1 = min(idx0 + 1, srcMax)
            val local = srcPos - idx0
            out[i * 2] = stroke.pts[idx0 * 2] + (stroke.pts[idx1 * 2] - stroke.pts[idx0 * 2]) * local
            out[i * 2 + 1] = stroke.pts[idx0 * 2 + 1] + (stroke.pts[idx1 * 2 + 1] - stroke.pts[idx0 * 2 + 1]) * local
        }
        return out
    }
}
