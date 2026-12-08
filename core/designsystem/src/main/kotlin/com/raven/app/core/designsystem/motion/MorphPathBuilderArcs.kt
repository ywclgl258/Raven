package com.raven.app.core.designsystem.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Appends an SVG-style elliptical arc from the current point to `(x, y)`,
 * subdivided into cubic Bezier curves.
 */
internal fun MorphPathBuilder.arcTo(
    rx: Float,
    ry: Float,
    xAxisRotationDeg: Float,
    largeArc: Boolean,
    sweep: Boolean,
    x: Float,
    y: Float,
): MorphPathBuilder = apply {
    if (
        !rx.isFinite() || !ry.isFinite() ||
        !xAxisRotationDeg.isFinite() || !x.isFinite() || !y.isFinite()
    ) {
        return@apply
    }
    ensureStart(x, y)
    val x0 = curX.toDouble()
    val y0 = curY.toDouble()
    val x1 = x.toDouble()
    val y1 = y.toDouble()
    if (abs(x0 - x1) < 1e-6 && abs(y0 - y1) < 1e-6) return@apply

    var arx = abs(rx.toDouble())
    var ary = abs(ry.toDouble())
    if (arx < 1e-6 || ary < 1e-6) {
        return lineTo(x, y)
    }

    val phi = Math.toRadians(xAxisRotationDeg.toDouble())
    val cosPhi = cos(phi)
    val sinPhi = sin(phi)

    val dx2 = (x0 - x1) * 0.5
    val dy2 = (y0 - y1) * 0.5
    val x1p = cosPhi * dx2 + sinPhi * dy2
    val y1p = -sinPhi * dx2 + cosPhi * dy2

    val rxSq = arx * arx
    val rySq = ary * ary
    val x1pSq = x1p * x1p
    val y1pSq = y1p * y1p

    val lambda = x1pSq / rxSq + y1pSq / rySq
    if (lambda > 1.0) {
        val scale = sqrt(lambda)
        arx *= scale
        ary *= scale
    }

    val rx2 = arx * arx
    val ry2 = ary * ary
    val num = max(0.0, rx2 * ry2 - rx2 * y1pSq - ry2 * x1pSq)
    val den = rx2 * y1pSq + ry2 * x1pSq
    val factor = if (den < 1e-12) 0.0 else sqrt(num / den) * if (largeArc == sweep) -1.0 else 1.0

    val cxp = factor * (arx * y1p / ary)
    val cyp = factor * (-ary * x1p / arx)

    val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x1) * 0.5
    val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y1) * 0.5

    fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val len = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
        if (len < 1e-12) return 0.0
        val ang = acos((dot / len).coerceIn(-1.0, 1.0))
        return if (ux * vy - uy * vx < 0.0) -ang else ang
    }

    val ux = (x1p - cxp) / arx
    val uy = (y1p - cyp) / ary
    val vx = (-x1p - cxp) / arx
    val vy = (-y1p - cyp) / ary

    val theta1 = vecAngle(1.0, 0.0, ux, uy)
    var dTheta = vecAngle(ux, uy, vx, vy)
    if (!sweep && dTheta > 0.0) dTheta -= 2.0 * PI
    if (sweep && dTheta < 0.0) dTheta += 2.0 * PI

    val segCount = max(1, kotlin.math.ceil(abs(dTheta) / (PI * 0.5)).toInt())
    val delta = dTheta / segCount
    val alpha = (4.0 / 3.0) * tan(delta * 0.25)

    var angle = theta1
    for (i in 0 until segCount) {
        val nextAngle = angle + delta
        val cos1 = cos(angle)
        val sin1 = sin(angle)
        val cos2 = cos(nextAngle)
        val sin2 = sin(nextAngle)

        val p1x = cos1 - alpha * sin1
        val p1y = sin1 + alpha * cos1
        val p2x = cos2 + alpha * sin2
        val p2y = sin2 - alpha * cos2

        val c1x = cx + cosPhi * (arx * p1x) - sinPhi * (ary * p1y)
        val c1y = cy + sinPhi * (arx * p1x) + cosPhi * (ary * p1y)
        val c2x = cx + cosPhi * (arx * p2x) - sinPhi * (ary * p2y)
        val c2y = cy + sinPhi * (arx * p2x) + cosPhi * (ary * p2y)
        val ex = if (i == segCount - 1) x1 else cx + cosPhi * (arx * cos2) - sinPhi * (ary * sin2)
        val ey = if (i == segCount - 1) y1 else cy + sinPhi * (arx * cos2) + cosPhi * (ary * sin2)

        cubicTo(
            c1x.toFloat(),
            c1y.toFloat(),
            c2x.toFloat(),
            c2y.toFloat(),
            ex.toFloat(),
            ey.toFloat(),
        )
        angle = nextAngle
    }
}

/**
 * Appends a circular arc centered at `(cx, cy)` with [radius], starting at [startAngleDeg]
 * (0° = +X, 90° = +Y) and sweeping [sweepAngleDeg].
 */
internal fun MorphPathBuilder.arcCenter(
    cx: Float,
    cy: Float,
    radius: Float,
    startAngleDeg: Float,
    sweepAngleDeg: Float,
    moveToStart: Boolean = !hasPoint,
): MorphPathBuilder = apply {
    if (
        !cx.isFinite() || !cy.isFinite() || !radius.isFinite() ||
        !startAngleDeg.isFinite() || !sweepAngleDeg.isFinite() || radius <= 0f
    ) {
        return@apply
    }
    val startRad = Math.toRadians(startAngleDeg.toDouble())
    val sweepRad = Math.toRadians(sweepAngleDeg.toDouble())
    val sx = (cx + radius * cos(startRad)).toFloat()
    val sy = (cy + radius * sin(startRad)).toFloat()
    if (moveToStart) {
        moveTo(sx, sy)
    } else {
        lineTo(sx, sy)
    }

    val segCount = max(1, kotlin.math.ceil(abs(sweepRad) / (PI * 0.5)).toInt())
    val delta = sweepRad / segCount
    val alpha = (4.0 / 3.0) * tan(delta * 0.25)
    var angle = startRad
    for (i in 0 until segCount) {
        val next = angle + delta
        val cos1 = cos(angle)
        val sin1 = sin(angle)
        val cos2 = cos(next)
        val sin2 = sin(next)

        val c1x = cx + radius * (cos1 - alpha * sin1)
        val c1y = cy + radius * (sin1 + alpha * cos1)
        val c2x = cx + radius * (cos2 + alpha * sin2)
        val c2y = cy + radius * (sin2 - alpha * cos2)
        val ex = cx + radius * cos2
        val ey = cy + radius * sin2

        cubicTo(
            c1x.toFloat(),
            c1y.toFloat(),
            c2x.toFloat(),
            c2y.toFloat(),
            ex.toFloat(),
            ey.toFloat(),
        )
        angle = next
    }
}
