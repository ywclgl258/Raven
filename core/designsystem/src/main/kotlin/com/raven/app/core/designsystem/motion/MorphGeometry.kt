package com.raven.app.core.designsystem.motion

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 标准 24f×24f 视口下的路径段、路径构建器与描边模型。 */

@Immutable
sealed interface MorphSegment {
    @Immutable
    data class MoveTo(val x: Float, val y: Float) : MorphSegment

    @Immutable
    data class LineTo(val x: Float, val y: Float) : MorphSegment

    @Immutable
    data class QuadTo(
        val cx: Float,
        val cy: Float,
        val x: Float,
        val y: Float,
    ) : MorphSegment

    @Immutable
    data class CubicTo(
        val c1x: Float,
        val c1y: Float,
        val c2x: Float,
        val c2y: Float,
        val x: Float,
        val y: Float,
    ) : MorphSegment
}

/**
 * Fluent builder for constructing a [MorphStroke] in canonical `24f x 24f` viewBox coordinates.
 */
class MorphPathBuilder {
    private val segments = mutableListOf<MorphSegment>()
    internal var curX = 0f
    internal var curY = 0f
    private var startX = 0f
    private var startY = 0f
    internal var hasPoint = false

    fun moveTo(x: Float, y: Float): MorphPathBuilder = apply {
        if (!x.isFinite() || !y.isFinite()) return@apply
        segments.add(MorphSegment.MoveTo(x, y))
        curX = x
        curY = y
        startX = x
        startY = y
        hasPoint = true
    }

    fun lineTo(x: Float, y: Float): MorphPathBuilder = apply {
        if (!x.isFinite() || !y.isFinite()) return@apply
        ensureStart(x, y)
        segments.add(MorphSegment.LineTo(x, y))
        curX = x
        curY = y
    }

    fun quadTo(cx: Float, cy: Float, x: Float, y: Float): MorphPathBuilder = apply {
        if (!cx.isFinite() || !cy.isFinite() || !x.isFinite() || !y.isFinite()) return@apply
        ensureStart(x, y)
        segments.add(MorphSegment.QuadTo(cx, cy, x, y))
        curX = x
        curY = y
    }

    fun cubicTo(
        c1x: Float,
        c1y: Float,
        c2x: Float,
        c2y: Float,
        x: Float,
        y: Float,
    ): MorphPathBuilder = apply {
        if (
            !c1x.isFinite() || !c1y.isFinite() ||
            !c2x.isFinite() || !c2y.isFinite() ||
            !x.isFinite() || !y.isFinite()
        ) {
            return@apply
        }
        ensureStart(x, y)
        segments.add(MorphSegment.CubicTo(c1x, c1y, c2x, c2y, x, y))
        curX = x
        curY = y
    }

    /**
     * Appends a full circle centered at `(cx, cy)` with radius [r].
     */
    fun circle(cx: Float, cy: Float, r: Float): MorphPathBuilder = apply {
        if (!cx.isFinite() || !cy.isFinite() || !r.isFinite() || r <= 0f) return@apply
        val k = 0.5522847498f * r
        moveTo(cx + r, cy)
        cubicTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
        cubicTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
        cubicTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
        cubicTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    }

    /**
     * Appends an axis-aligned rounded rectangle `[left, top, right, bottom]`.
     */
    fun roundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rx: Float,
        ry: Float = rx,
    ): MorphPathBuilder = apply {
        if (
            !left.isFinite() || !top.isFinite() || !right.isFinite() ||
            !bottom.isFinite() || !rx.isFinite() || !ry.isFinite()
        ) {
            return@apply
        }
        val l = min(left, right)
        val r = max(left, right)
        val t = min(top, bottom)
        val b = max(top, bottom)
        val crx = rx.coerceIn(0f, (r - l) * 0.5f)
        val cry = ry.coerceIn(0f, (b - t) * 0.5f)
        if (crx <= 1e-4f || cry <= 1e-4f) {
            moveTo(l, t)
            lineTo(r, t)
            lineTo(r, b)
            lineTo(l, b)
            lineTo(l, t)
            return@apply
        }
        val kx = 0.5522847498f * crx
        val ky = 0.5522847498f * cry
        moveTo(l + crx, t)
        lineTo(r - crx, t)
        cubicTo(r - crx + kx, t, r, t + cry - ky, r, t + cry)
        lineTo(r, b - cry)
        cubicTo(r, b - cry + ky, r - crx + kx, b, r - crx, b)
        lineTo(l + crx, b)
        cubicTo(l + crx - kx, b, l, b - cry + ky, l, b - cry)
        lineTo(l, t + cry)
        cubicTo(l, t + cry - ky, l + crx - kx, t, l + crx, t)
    }

    fun close(): MorphPathBuilder = apply {
        if (hasPoint && (abs(curX - startX) > 1e-4f || abs(curY - startY) > 1e-4f)) {
            lineTo(startX, startY)
        }
    }

    internal fun buildSegments(): List<MorphSegment> = segments.toList()

    internal fun ensureStart(x: Float, y: Float) {
        if (!hasPoint) {
            moveTo(x, y)
        }
    }
}

/**
 * Single subpath stroke in canonical `24f x 24f` viewBox coordinates.
 */
@Immutable
data class MorphStroke(
    val segments: List<MorphSegment>,
    val closed: Boolean,
    val fill: Boolean = false,
) {
    companion object {
        fun build(
            closed: Boolean = false,
            fill: Boolean = false,
            block: MorphPathBuilder.() -> Unit,
        ): MorphStroke {
            val builder = MorphPathBuilder().apply(block)
            return MorphStroke(
                segments = builder.buildSegments(),
                closed = closed,
                fill = fill,
            )
        }

        fun line(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            fill: Boolean = false,
        ): MorphStroke = build(closed = false, fill = fill) {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }

        fun polyline(
            vararg points: Pair<Float, Float>,
            closed: Boolean = false,
            fill: Boolean = false,
        ): MorphStroke = build(closed = closed, fill = fill) {
            if (points.isNotEmpty()) {
                moveTo(points[0].first, points[0].second)
                for (i in 1 until points.size) {
                    lineTo(points[i].first, points[i].second)
                }
            }
        }

        fun circle(
            cx: Float,
            cy: Float,
            r: Float,
            fill: Boolean = false,
        ): MorphStroke = build(closed = true, fill = fill) {
            circle(cx, cy, r)
        }

        fun roundRect(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            rx: Float,
            ry: Float = rx,
            fill: Boolean = false,
        ): MorphStroke = build(closed = true, fill = fill) {
            roundRect(left, top, right, bottom, rx, ry)
        }

        fun arc(
            cx: Float,
            cy: Float,
            r: Float,
            startAngleDeg: Float,
            sweepAngleDeg: Float,
            closed: Boolean = false,
            fill: Boolean = false,
        ): MorphStroke = build(closed = closed, fill = fill) {
            arcCenter(cx, cy, r, startAngleDeg, sweepAngleDeg, moveToStart = true)
        }
    }
}
