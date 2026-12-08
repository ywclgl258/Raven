package com.raven.app.core.designsystem.motion

import kotlin.math.acos
import kotlin.math.hypot

internal object MorphFlatten {
    internal data class FlattenedPiece(
        val xs: FloatArray,
        val ys: FloatArray,
        val cumLen: FloatArray,
        val totalLen: Float,
        val startDx: Float,
        val startDy: Float,
        val endDx: Float,
        val endDy: Float,
    )

    // Complexity matches the pre-split MorphIconEngine.flattenPieces waiver; kept local so moving
    // the function does not reshuffle the shared detekt baseline.
    @Suppress("CyclomaticComplexMethod")
    internal fun flattenPieces(stroke: MorphStroke): List<FlattenedPiece> {
        val pieces = mutableListOf<FlattenedPiece>()
        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f
        var hasStart = false

        for (seg in stroke.segments) {
            when (seg) {
                is MorphSegment.MoveTo -> {
                    if (seg.x.isFinite() && seg.y.isFinite()) {
                        curX = seg.x
                        curY = seg.y
                        if (!hasStart) {
                            startX = curX
                            startY = curY
                            hasStart = true
                        }
                    }
                }
                is MorphSegment.LineTo -> {
                    if (seg.x.isFinite() && seg.y.isFinite()) {
                        if (!hasStart) {
                            startX = curX
                            startY = curY
                            hasStart = true
                        }
                        val piece = buildLinePiece(curX, curY, seg.x, seg.y)
                        if (piece.totalLen > MorphIconEngine.EPSILON) {
                            pieces.add(piece)
                        }
                        curX = seg.x
                        curY = seg.y
                    }
                }
                is MorphSegment.QuadTo -> {
                    if (seg.cx.isFinite() && seg.cy.isFinite() && seg.x.isFinite() && seg.y.isFinite()) {
                        if (!hasStart) {
                            startX = curX
                            startY = curY
                            hasStart = true
                        }
                        val piece = buildQuadPiece(curX, curY, seg.cx, seg.cy, seg.x, seg.y)
                        if (piece.totalLen > MorphIconEngine.EPSILON) {
                            pieces.add(piece)
                        }
                        curX = seg.x
                        curY = seg.y
                    }
                }
                is MorphSegment.CubicTo -> {
                    if (
                        seg.c1x.isFinite() && seg.c1y.isFinite() &&
                        seg.c2x.isFinite() && seg.c2y.isFinite() &&
                        seg.x.isFinite() && seg.y.isFinite()
                    ) {
                        if (!hasStart) {
                            startX = curX
                            startY = curY
                            hasStart = true
                        }
                        val piece = buildCubicPiece(
                            curX,
                            curY,
                            seg.c1x,
                            seg.c1y,
                            seg.c2x,
                            seg.c2y,
                            seg.x,
                            seg.y,
                        )
                        if (piece.totalLen > MorphIconEngine.EPSILON) {
                            pieces.add(piece)
                        }
                        curX = seg.x
                        curY = seg.y
                    }
                }
            }
        }

        if (stroke.closed && hasStart) {
            val closeDist = hypot(startX - curX, startY - curY)
            if (closeDist > 1e-4f) {
                pieces.add(buildLinePiece(curX, curY, startX, startY))
            }
        }

        if (pieces.isEmpty() && hasStart) {
            pieces.add(buildLinePiece(startX, startY, startX, startY))
        }
        return pieces
    }

    private fun buildLinePiece(x0: Float, y0: Float, x1: Float, y1: Float): FlattenedPiece {
        val len = hypot(x1 - x0, y1 - y0)
        val dx = if (len > MorphIconEngine.EPSILON) (x1 - x0) / len else 1f
        val dy = if (len > MorphIconEngine.EPSILON) (y1 - y0) / len else 0f
        return FlattenedPiece(
            xs = floatArrayOf(x0, x1),
            ys = floatArrayOf(y0, y1),
            cumLen = floatArrayOf(0f, len),
            totalLen = len,
            startDx = dx,
            startDy = dy,
            endDx = dx,
            endDy = dy,
        )
    }

    private fun buildQuadPiece(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
    ): FlattenedPiece {
        val xs = FloatArray(MorphIconEngine.CURVE_STEPS + 1)
        val ys = FloatArray(MorphIconEngine.CURVE_STEPS + 1)
        for (i in 0..MorphIconEngine.CURVE_STEPS) {
            val t = i.toFloat() / MorphIconEngine.CURVE_STEPS
            val u = 1f - t
            xs[i] = u * u * x0 + 2f * u * t * cx + t * t * x1
            ys[i] = u * u * y0 + 2f * u * t * cy + t * t * y1
        }
        return finalizeCurvePiece(xs, ys)
    }

    private fun buildCubicPiece(
        x0: Float,
        y0: Float,
        c1x: Float,
        c1y: Float,
        c2x: Float,
        c2y: Float,
        x1: Float,
        y1: Float,
    ): FlattenedPiece {
        val xs = FloatArray(MorphIconEngine.CURVE_STEPS + 1)
        val ys = FloatArray(MorphIconEngine.CURVE_STEPS + 1)
        for (i in 0..MorphIconEngine.CURVE_STEPS) {
            val t = i.toFloat() / MorphIconEngine.CURVE_STEPS
            val u = 1f - t
            val u2 = u * u
            val t2 = t * t
            xs[i] = u2 * u * x0 + 3f * u2 * t * c1x + 3f * u * t2 * c2x + t2 * t * x1
            ys[i] = u2 * u * y0 + 3f * u2 * t * c1y + 3f * u * t2 * c2y + t2 * t * y1
        }
        return finalizeCurvePiece(xs, ys)
    }

    private fun finalizeCurvePiece(xs: FloatArray, ys: FloatArray): FlattenedPiece {
        val cumLen = FloatArray(xs.size)
        var acc = 0f
        for (i in 1 until xs.size) {
            acc += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            cumLen[i] = acc
        }
        var sDx = 1f
        var sDy = 0f
        for (i in 1 until xs.size) {
            val d = hypot(xs[i] - xs[0], ys[i] - ys[0])
            if (d > MorphIconEngine.EPSILON) {
                sDx = (xs[i] - xs[0]) / d
                sDy = (ys[i] - ys[0]) / d
                break
            }
        }
        var eDx = sDx
        var eDy = sDy
        val last = xs.lastIndex
        for (i in last - 1 downTo 0) {
            val d = hypot(xs[last] - xs[i], ys[last] - ys[i])
            if (d > MorphIconEngine.EPSILON) {
                eDx = (xs[last] - xs[i]) / d
                eDy = (ys[last] - ys[i]) / d
                break
            }
        }
        return FlattenedPiece(
            xs = xs,
            ys = ys,
            cumLen = cumLen,
            totalLen = acc,
            startDx = sDx,
            startDy = sDy,
            endDx = eDx,
            endDy = eDy,
        )
    }

    internal fun tangentDiscontinuity(dx1: Float, dy1: Float, dx2: Float, dy2: Float): Float {
        val dot = (dx1 * dx2 + dy1 * dy2).coerceIn(-1f, 1f)
        return acos(dot)
    }
}
