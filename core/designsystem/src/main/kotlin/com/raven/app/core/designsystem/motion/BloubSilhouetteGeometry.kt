package com.raven.app.core.designsystem.motion

import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TWO_PI: Float = (2.0 * PI).toFloat()
private const val PI_F: Float = PI.toFloat()

/**
 * Zero-allocation interpolation between silhouettes [a] and [b] at fraction [t] (`0f..1f`),
 * writing into [out] and using shortest-angle wrap across `±PI` for rotation.
 */
fun blendSilhouettes(
    a: BloubSilhouette,
    b: BloubSilhouette,
    t: Float,
    out: BloubSilhouette,
): BloubSilhouette {
    val u = if (t.isFinite()) t.coerceIn(0f, 1f) else 0f
    val count = minOf(a.radii.size, b.radii.size, out.radii.size)
    for (i in 0 until count) {
        val ra = sanitizeFinite(a.radii[i], 1f)
        val rb = sanitizeFinite(b.radii[i], 1f)
        out.radii[i] = ra + (rb - ra) * u
    }
    for (i in count until out.radii.size) {
        out.radii[i] = 1f
    }
    val rotA = sanitizeFinite(a.rot, 0f)
    val rotB = sanitizeFinite(b.rot, 0f)
    val deltaRot = shortestAngleDelta(rotA, rotB)
    out.rot = when {
        u <= 0f -> rotA
        u >= 1f -> rotB
        else -> wrapAngle(rotA + deltaRot * u)
    }
    val cxA = sanitizeFinite(a.cx, 0f)
    val cxB = sanitizeFinite(b.cx, 0f)
    val cyA = sanitizeFinite(a.cy, 0f)
    val cyB = sanitizeFinite(b.cy, 0f)
    val sxA = sanitizeFinite(a.sx, 1f)
    val sxB = sanitizeFinite(b.sx, 1f)
    val syA = sanitizeFinite(a.sy, 1f)
    val syB = sanitizeFinite(b.sy, 1f)
    out.cx = cxA + (cxB - cxA) * u
    out.cy = cyA + (cyB - cyA) * u
    out.sx = sxA + (sxB - sxA) * u
    out.sy = syA + (syB - syA) * u
    return out
}

/**
 * Projects [silhouette] samples into interleaved `[x0, y0, x1, y1, ...]` screen coordinates inside
 * [outPoints], returning the number of projected vertices (`0` if inputs are invalid).
 */
fun projectSilhouettePoints(
    silhouette: BloubSilhouette,
    centerX: Float,
    centerY: Float,
    baseRadius: Float,
    outPoints: FloatArray,
): Int {
    if (!centerX.isFinite() || !centerY.isFinite() || !baseRadius.isFinite() || baseRadius <= 0f) {
        return 0
    }
    val count = minOf(silhouette.radii.size, outPoints.size / 2)
    if (count < 3) return 0

    val rot = sanitizeFinite(silhouette.rot, 0f)
    val cx = sanitizeFinite(silhouette.cx, 0f)
    val cy = sanitizeFinite(silhouette.cy, 0f)
    val sx = sanitizeFinite(silhouette.sx, 1f)
    val sy = sanitizeFinite(silhouette.sy, 1f)
    val cosR = cos(rot)
    val sinR = sin(rot)
    val originX = centerX + cx * baseRadius
    val originY = centerY + cy * baseRadius

    for (i in 0 until count) {
        val theta = TWO_PI * i / count
        val r = sanitizeFinite(silhouette.radii[i], 1f).coerceAtLeast(0.05f) * baseRadius
        val lx = r * cos(theta) * sx
        val ly = r * sin(theta) * sy
        outPoints[i * 2] = originX + (lx * cosR - ly * sinR)
        outPoints[i * 2 + 1] = originY + (lx * sinR + ly * cosR)
    }
    return count
}

/**
 * Writes a closed C1-continuous Catmull-Rom cubic Bézier curve from interleaved [pointsXY] into
 * [outPath] without allocating temporary point objects.
 */
fun writeCatmullRomClosedPath(
    pointsXY: FloatArray,
    pointCount: Int,
    outPath: Path,
    tension: Float = 1f,
) {
    outPath.reset()
    val safeCount = minOf(pointCount, pointsXY.size / 2)
    if (safeCount < 3) return
    val factor = (if (tension.isFinite()) tension.coerceIn(0f, 2f) else 1f) / 6f

    val startX = sanitizeFinite(pointsXY[0], 0f)
    val startY = sanitizeFinite(pointsXY[1], 0f)
    outPath.moveTo(startX, startY)

    for (i in 0 until safeCount) {
        val i0 = (i - 1 + safeCount) % safeCount
        val i1 = i
        val i2 = (i + 1) % safeCount
        val i3 = (i + 2) % safeCount

        val p0x = sanitizeFinite(pointsXY[i0 * 2], startX)
        val p0y = sanitizeFinite(pointsXY[i0 * 2 + 1], startY)
        val p1x = sanitizeFinite(pointsXY[i1 * 2], startX)
        val p1y = sanitizeFinite(pointsXY[i1 * 2 + 1], startY)
        val p2x = sanitizeFinite(pointsXY[i2 * 2], startX)
        val p2y = sanitizeFinite(pointsXY[i2 * 2 + 1], startY)
        val p3x = sanitizeFinite(pointsXY[i3 * 2], startX)
        val p3y = sanitizeFinite(pointsXY[i3 * 2 + 1], startY)

        val c1x = p1x + (p2x - p0x) * factor
        val c1y = p1y + (p2y - p0y) * factor
        val c2x = p2x - (p3x - p1x) * factor
        val c2y = p2y - (p3y - p1y) * factor

        outPath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)
    }
    outPath.close()
}

/**
 * Smooth periodic harmonic noise in `[-1f, 1f]` guaranteed to repeat seamlessly every [period]
 * units of [t] for living idle gaze drift and organic breathing.
 */
fun loopNoise(
    t: Float,
    period: Float = 1f,
    seed: Float = 0f,
): Float {
    if (!t.isFinite() || !period.isFinite() || period <= 0f || !seed.isFinite()) return 0f
    val wrapped = ((t / period) % 1f).let { if (it < 0f) it + 1f else it }
    val phase = wrapped * (2.0 * PI)
    val s = seed.toDouble() * 1.61803398875
    val n1 = sin(phase + s * 2.13)
    val n2 = 0.55 * cos(2.0 * phase - s * 3.71)
    val n3 = 0.28 * sin(3.0 * phase + s * 5.29)
    val n4 = 0.14 * cos(5.0 * phase - s * 1.47)
    return ((n1 + n2 + n3 + n4) / 1.97).toFloat().coerceIn(-1f, 1f)
}

private fun shortestAngleDelta(from: Float, to: Float): Float {
    var diff = (to - from) % TWO_PI
    if (diff > PI_F) diff -= TWO_PI
    if (diff < -PI_F) diff += TWO_PI
    return diff
}

private fun wrapAngle(angle: Float): Float {
    var wrapped = angle % TWO_PI
    if (wrapped > PI_F) wrapped -= TWO_PI
    if (wrapped <= -PI_F) wrapped += TWO_PI
    return wrapped
}
