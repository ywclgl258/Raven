package com.raven.app.core.designsystem.motion

import kotlin.math.abs
import kotlin.math.max

internal object MorphResample {
    private data class Span(
        val startS: Float,
        val endS: Float,
        val length: Float,
    )

    /**
     * Resamples a single [MorphStroke] to [samples] points using arc-length parameterization,
     * anchoring vertices whose tangent discontinuity exceeds `PI / 8`.
     */
    internal fun resampleStroke(
        stroke: MorphStroke,
        samples: Int = MorphIconEngine.DEFAULT_SAMPLES,
    ): SampledStroke {
        val count = samples.coerceAtLeast(2)
        val pieces = MorphFlatten.flattenPieces(stroke)
        if (pieces.isEmpty()) {
            return MorphPairing.degenerateSampledStroke(
                MorphIconEngine.VIEWBOX_CENTER,
                MorphIconEngine.VIEWBOX_CENTER,
                count,
                stroke.closed,
                stroke.fill,
            )
        }

        val totalLen = pieces.sumOf { it.totalLen.toDouble() }.toFloat()
        if (!totalLen.isFinite() || totalLen <= MorphIconEngine.EPSILON) {
            val fx = pieces[0].xs[0]
            val fy = pieces[0].ys[0]
            return MorphPairing.degenerateSampledStroke(fx, fy, count, stroke.closed, stroke.fill)
        }

        // Cumulative arc length at start of each piece + total end.
        val pieceOffsets = FloatArray(pieces.size + 1)
        var acc = 0f
        for (i in pieces.indices) {
            pieceOffsets[i] = acc
            acc += pieces[i].totalLen
        }
        pieceOffsets[pieces.size] = acc

        // Detect corners where tangent discontinuity > PI / 8.
        val rawAnchors = mutableListOf<Float>()
        val rawAnchorAngles = mutableListOf<Float>()
        rawAnchors.add(0f)
        rawAnchorAngles.add(Float.POSITIVE_INFINITY) // start is always anchored

        for (i in 0 until pieces.size - 1) {
            val prev = pieces[i]
            val next = pieces[i + 1]
            val ang = MorphFlatten.tangentDiscontinuity(prev.endDx, prev.endDy, next.startDx, next.startDy)
            if (ang > MorphIconEngine.CORNER_ANGLE_THRESHOLD_RAD) {
                rawAnchors.add(pieceOffsets[i + 1])
                rawAnchorAngles.add(ang)
            }
        }
        if (!stroke.closed) {
            rawAnchors.add(acc)
            rawAnchorAngles.add(Float.POSITIVE_INFINITY)
        }

        // Deduplicate nearly-coincident anchors.
        val anchors = mutableListOf<Float>()
        val anchorAngles = mutableListOf<Float>()
        for (i in rawAnchors.indices) {
            val s = rawAnchors[i]
            val ang = rawAnchorAngles[i]
            if (anchors.isEmpty() || abs(s - anchors.last()) > 1e-4f) {
                if (!stroke.closed || abs(s - acc) > 1e-4f || anchors.isEmpty()) {
                    anchors.add(s)
                    anchorAngles.add(ang)
                }
            } else if (ang > anchorAngles.last()) {
                anchorAngles[anchorAngles.lastIndex] = ang
            }
        }

        // Cap anchors so every span can receive at least 1 interval.
        val maxAnchors = if (stroke.closed) count else count
        if (anchors.size > maxAnchors) {
            trimAnchors(anchors, anchorAngles, maxAnchors, stroke.closed)
        }

        val spans = buildList {
            if (stroke.closed) {
                for (i in anchors.indices) {
                    val s0 = anchors[i]
                    val s1 = if (i == anchors.lastIndex) acc + anchors[0] else anchors[i + 1]
                    add(Span(s0, s1, max(0f, s1 - s0)))
                }
            } else {
                for (i in 0 until anchors.size - 1) {
                    val s0 = anchors[i]
                    val s1 = anchors[i + 1]
                    add(Span(s0, s1, max(0f, s1 - s0)))
                }
            }
        }

        val totalIntervals = if (stroke.closed) count else count - 1
        val intervalsPerSpan = apportionIntervals(spans, totalIntervals)

        val pts = FloatArray(count * 2)
        var outIdx = 0
        for (sIdx in spans.indices) {
            val span = spans[sIdx]
            val k = intervalsPerSpan[sIdx]
            for (step in 0 until k) {
                if (outIdx >= count) break
                val frac = step.toFloat() / k.toFloat()
                val arcS = (span.startS + span.length * frac) % acc
                evaluateAtArcLength(pieces, pieceOffsets, arcS, pts, outIdx * 2)
                outIdx++
            }
        }
        if (!stroke.closed && outIdx < count) {
            val lastPiece = pieces.last()
            pts[(count - 1) * 2] = lastPiece.xs.last()
            pts[(count - 1) * 2 + 1] = lastPiece.ys.last()
        } else {
            while (outIdx < count) {
                val lastIdx = max(0, outIdx - 1) * 2
                pts[outIdx * 2] = pts[lastIdx]
                pts[outIdx * 2 + 1] = pts[lastIdx + 1]
                outIdx++
            }
        }

        return SampledStroke(pts = pts, closed = stroke.closed, fill = stroke.fill)
    }

    /**
     * Resamples every stroke in [glyph] to [samples] points each.
     */
    internal fun resampleGlyph(
        glyph: RavenMorphGlyph,
        samples: Int = MorphIconEngine.DEFAULT_SAMPLES,
    ): List<SampledStroke> = glyph.strokes.map { resampleStroke(it, samples) }

    private fun trimAnchors(
        anchors: MutableList<Float>,
        angles: MutableList<Float>,
        maxCount: Int,
        closed: Boolean,
    ) {
        val minKeepIdx = 1
        val maxKeepIdx = if (closed) anchors.lastIndex else anchors.lastIndex - 1
        while (anchors.size > maxCount && maxKeepIdx >= minKeepIdx) {
            var weakestIdx = -1
            var weakestAngle = Float.POSITIVE_INFINITY
            val upper = if (closed) anchors.lastIndex else anchors.lastIndex - 1
            for (i in 1..upper) {
                if (angles[i] < weakestAngle) {
                    weakestAngle = angles[i]
                    weakestIdx = i
                }
            }
            if (weakestIdx < 0) break
            anchors.removeAt(weakestIdx)
            angles.removeAt(weakestIdx)
        }
    }

    private fun apportionIntervals(spans: List<Span>, totalIntervals: Int): IntArray {
        val n = spans.size
        val counts = IntArray(n) { 1 }
        var remaining = totalIntervals - n
        if (remaining <= 0) return counts

        val totalLen = spans.sumOf { it.length.toDouble() }.toFloat()
        if (totalLen <= MorphIconEngine.EPSILON) {
            var idx = 0
            while (remaining > 0) {
                counts[idx % n]++
                remaining--
                idx++
            }
            return counts
        }

        val remainders = FloatArray(n)
        for (i in 0 until n) {
            val exact = remaining.toFloat() * (spans[i].length / totalLen)
            val floor = exact.toInt()
            counts[i] += floor
            remainders[i] = exact - floor
        }
        var allocated = counts.sum()
        while (allocated < totalIntervals) {
            var bestIdx = 0
            for (i in 1 until n) {
                if (remainders[i] > remainders[bestIdx]) {
                    bestIdx = i
                }
            }
            counts[bestIdx]++
            remainders[bestIdx] = -1f
            allocated++
        }
        return counts
    }

    private fun evaluateAtArcLength(
        pieces: List<MorphFlatten.FlattenedPiece>,
        pieceOffsets: FloatArray,
        arcS: Float,
        outPts: FloatArray,
        outOffset: Int,
    ) {
        val total = pieceOffsets.last()
        val s = arcS.coerceIn(0f, total)
        var pIdx = 0
        while (pIdx < pieces.size - 1 && s > pieceOffsets[pIdx + 1]) {
            pIdx++
        }
        val piece = pieces[pIdx]
        val localS = (s - pieceOffsets[pIdx]).coerceIn(0f, piece.totalLen)
        val cum = piece.cumLen
        var lo = 0
        var hi = cum.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= localS) lo = mid else hi = mid
        }
        val segLen = cum[hi] - cum[lo]
        val t = if (segLen > MorphIconEngine.EPSILON) ((localS - cum[lo]) / segLen).coerceIn(0f, 1f) else 0f
        outPts[outOffset] = piece.xs[lo] + (piece.xs[hi] - piece.xs[lo]) * t
        outPts[outOffset + 1] = piece.ys[lo] + (piece.ys[hi] - piece.ys[lo]) * t
    }
}
