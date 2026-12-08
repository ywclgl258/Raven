package com.raven.app.core.designsystem.motion

import kotlin.math.sqrt

internal object MorphPairing {
    /**
     * Pairs source and target sampled strokes:
     * - For `p == q`: minimum-cost optimal bijection via the Hungarian algorithm.
     * - For `p != q`: minimum-cost surjection where every stroke on both sides is covered
     *   (supporting smooth `1 -> 2` Play/Pause and `4 -> 3` Grid/List transitions).
     */
    internal fun pairSubpaths(
        from: List<SampledStroke>,
        to: List<SampledStroke>,
        samples: Int = MorphIconEngine.DEFAULT_SAMPLES,
    ): List<Pair<SampledStroke, SampledStroke>> {
        if (from.isEmpty() && to.isEmpty()) return emptyList()
        val count = samples.coerceAtLeast(2)
        if (from.isEmpty()) {
            return to.map { target ->
                val (cx, cy) = computeCentroid(target.pts)
                degenerateSampledStroke(cx, cy, count, target.closed, target.fill) to target
            }
        }
        if (to.isEmpty()) {
            return from.map { source ->
                val (cx, cy) = computeCentroid(source.pts)
                source to degenerateSampledStroke(cx, cy, count, source.closed, source.fill)
            }
        }

        val p = from.size
        val q = to.size
        val cost = Array(p) { i ->
            FloatArray(q) { j -> pairMatchCost(from[i], to[j]) }
        }

        if (p == q) {
            val assignment = hungarianSquare(cost)
            return List(p) { i -> from[i] to to[assignment[i]] }
        }

        if (p < q) {
            val assignment = hungarianRectangularRows(cost)
            val usedCols = BooleanArray(q)
            val result = ArrayList<Pair<SampledStroke, SampledStroke>>(q)
            for (i in 0 until p) {
                val j = assignment[i]
                usedCols[j] = true
                result.add(from[i] to to[j])
            }
            for (j in 0 until q) {
                if (!usedCols[j]) {
                    var bestI = 0
                    var bestCost = cost[0][j]
                    for (i in 1 until p) {
                        if (cost[i][j] < bestCost) {
                            bestCost = cost[i][j]
                            bestI = i
                        }
                    }
                    result.add(from[bestI] to to[j])
                }
            }
            return result
        }

        // p > q: transpose cost so every target j in 0 until q is matched once, then attach remaining sources.
        val transposed = Array(q) { j -> FloatArray(p) { i -> cost[i][j] } }
        val colAssignment = hungarianRectangularRows(transposed)
        val usedRows = BooleanArray(p)
        val result = ArrayList<Pair<SampledStroke, SampledStroke>>(p)
        for (j in 0 until q) {
            val i = colAssignment[j]
            usedRows[i] = true
            result.add(from[i] to to[j])
        }
        for (i in 0 until p) {
            if (!usedRows[i]) {
                var bestJ = 0
                var bestCost = cost[i][0]
                for (j in 1 until q) {
                    if (cost[i][j] < bestCost) {
                        bestCost = cost[i][j]
                        bestJ = j
                    }
                }
                result.add(from[i] to to[bestJ])
            }
        }
        return result
    }

    internal fun computeCentroid(pts: FloatArray): Pair<Float, Float> {
        val count = pts.size / 2
        if (count == 0) return MorphIconEngine.VIEWBOX_CENTER to MorphIconEngine.VIEWBOX_CENTER
        var sx = 0.0
        var sy = 0.0
        for (i in 0 until count) {
            sx += pts[i * 2]
            sy += pts[i * 2 + 1]
        }
        return (sx / count).toFloat() to (sy / count).toFloat()
    }

    internal fun degenerateSampledStroke(
        x: Float,
        y: Float,
        samples: Int,
        closed: Boolean,
        fill: Boolean,
    ): SampledStroke {
        val sx = if (x.isFinite()) x else MorphIconEngine.VIEWBOX_CENTER
        val sy = if (y.isFinite()) y else MorphIconEngine.VIEWBOX_CENTER
        val pts = FloatArray(samples * 2)
        for (i in 0 until samples) {
            pts[i * 2] = sx
            pts[i * 2 + 1] = sy
        }
        return SampledStroke(pts = pts, closed = closed, fill = fill)
    }

    private fun computeRmsRadius(pts: FloatArray, cx: Float, cy: Float): Float {
        val count = pts.size / 2
        if (count == 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val dx = pts[i * 2] - cx
            val dy = pts[i * 2 + 1] - cy
            sumSq += dx * dx + dy * dy
        }
        return sqrt(sumSq / count).toFloat()
    }

    private fun pairMatchCost(a: SampledStroke, b: SampledStroke): Float {
        val (ax, ay) = computeCentroid(a.pts)
        val (bx, by) = computeCentroid(b.pts)
        val ra = computeRmsRadius(a.pts, ax, ay)
        val rb = computeRmsRadius(b.pts, bx, by)
        val dx = ax - bx
        val dy = ay - by
        val dr = ra - rb
        val closedPenalty = if (a.closed != b.closed) 0.25f else 0f
        return dx * dx + dy * dy + 0.5f * dr * dr + closedPenalty
    }

    /**
     * Exact O(n^3) Hungarian assignment for square [cost] matrix.
     */
    private fun hungarianSquare(cost: Array<FloatArray>): IntArray =
        hungarianRectangularRows(cost)

    /**
     * Exact O(rows^2 * cols) Hungarian assignment where `rows <= cols`, returning column index per row.
     */
    private fun hungarianRectangularRows(cost: Array<FloatArray>): IntArray {
        val n = cost.size
        val m = cost[0].size
        val u = DoubleArray(n + 1)
        val v = DoubleArray(m + 1)
        val p = IntArray(m + 1)
        val way = IntArray(m + 1)

        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = DoubleArray(m + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(m + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                for (j in 1..m) {
                    if (!used[j]) {
                        val cur = cost[i0 - 1][j - 1].toDouble() - u[i0] - v[j]
                        if (cur < minv[j]) {
                            minv[j] = cur
                            way[j] = j0
                        }
                        if (minv[j] < delta) {
                            delta = minv[j]
                            j1 = j
                        }
                    }
                }
                for (j in 0..m) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)

            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }

        val result = IntArray(n)
        for (j in 1..m) {
            if (p[j] > 0) {
                result[p[j] - 1] = j - 1
            }
        }
        return result
    }
}
