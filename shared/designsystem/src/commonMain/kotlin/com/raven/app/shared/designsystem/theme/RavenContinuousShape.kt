package com.raven.app.shared.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val G2_EXTENDED_FRACTION = 0.5286651
private const val G2_ARC_FRACTION = 5.0 / 9.0
private const val G2_CURVATURE_SCALE = 1.0732051
private const val G2_CAPSULE_EXTENDED_FRACTION = G2_EXTENDED_FRACTION * 0.75
private const val RAD_TO_DEG = 180.0 / PI
private val INV_SQRT_2 = 1.0 / sqrt(2.0)

@Immutable
private class G2Bezier(
    val p0x: Double,
    val p0y: Double,
    val p1x: Double,
    val p1y: Double,
    val p2x: Double,
    val p2y: Double,
    val p3x: Double,
    val p3y: Double,
)

private val BaseRectBezier: G2Bezier = buildG2Bezier(
    extendedFraction = G2_EXTENDED_FRACTION,
    arcFraction = G2_ARC_FRACTION,
    bezierCurvatureScale = G2_CURVATURE_SCALE,
    arcCurvatureScale = G2_CURVATURE_SCALE,
)

/**
 * Pure-Kotlin G2 curvature-continuous rounded rectangle / squircle & progressive capsule shape
 * (zero curvature discontinuity at the tangent join). Used for 20dp+ buttons, dialogs, and sheets.
 */
@Immutable
class RavenContinuousRoundedShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (size.width <= 0f || size.height <= 0f) return Outline.Rectangle(size.toRect())
        if (topStart + topEnd + bottomEnd + bottomStart <= 0f) return Outline.Rectangle(size.toRect())

        val maxR = min(size.width, size.height) * 0.5f
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val tl = (if (isLtr) topStart else topEnd).coerceIn(0f, maxR)
        val tr = (if (isLtr) topEnd else topStart).coerceIn(0f, maxR)
        val br = (if (isLtr) bottomEnd else bottomStart).coerceIn(0f, maxR)
        val bl = (if (isLtr) bottomStart else bottomEnd).coerceIn(0f, maxR)

        val uniform = abs(tl - tr) < 0.05f && abs(tr - br) < 0.05f && abs(br - bl) < 0.05f
        if (uniform && abs(tl - maxR) < 0.05f) {
            if (abs(size.width - size.height) < 0.5f) {
                return Outline.Rounded(RoundRect(size.toRect(), CornerRadius(maxR, maxR)))
            }
            return Outline.Generic(
                if (size.width > size.height) {
                    buildHorizontalG2CapsulePath(size.width.toDouble(), size.height.toDouble())
                } else {
                    buildVerticalG2CapsulePath(size.width.toDouble(), size.height.toDouble())
                },
            )
        }
        return Outline.Generic(
            buildG2RoundedRectPath(
                width = size.width.toDouble(),
                height = size.height.toDouble(),
                tl = tl.toDouble(),
                tr = tr.toDouble(),
                br = br.toDouble(),
                bl = bl.toDouble(),
            ),
        )
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): RavenContinuousRoundedShape = RavenContinuousRoundedShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RavenContinuousRoundedShape) return false
        return topStart == other.topStart && topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd && bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }
}

@Stable
fun RavenContinuousRoundedShape(radius: Dp): RavenContinuousRoundedShape {
    val corner = CornerSize(radius)
    return RavenContinuousRoundedShape(corner, corner, corner, corner)
}

@Stable
fun RavenContinuousRoundedShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
): RavenContinuousRoundedShape = RavenContinuousRoundedShape(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)

@Stable
val RavenContinuousCapsuleShape: RavenContinuousRoundedShape =
    RavenContinuousRoundedShape(CornerSize(50), CornerSize(50), CornerSize(50), CornerSize(50))

private fun lerpDouble(a: Double, b: Double, t: Double): Double = a + (b - a) * t

private fun resolveHalfCornerBezier(ratioAxis: Double, ratioCorner: Double, extFracCorner: Double): G2Bezier {
    if (ratioAxis >= 0.9999 && ratioCorner >= 0.9999) return BaseRectBezier
    return buildG2Bezier(
        extendedFraction = extFracCorner * ratioAxis,
        arcFraction = G2_ARC_FRACTION * ratioCorner,
        bezierCurvatureScale = lerpDouble(1.0, G2_CURVATURE_SCALE, ratioAxis),
        arcCurvatureScale = 1.0 + (G2_CURVATURE_SCALE - 1.0) * ratioCorner,
    )
}

private fun buildG2Bezier(
    extendedFraction: Double,
    arcFraction: Double,
    bezierCurvatureScale: Double,
    arcCurvatureScale: Double,
): G2Bezier {
    val arcRad = PI * 0.5 * arcFraction
    val bezRad = (PI * 0.5 - arcRad) * 0.5
    val s = sin(bezRad)
    val c = cos(bezRad)
    if (abs(bezierCurvatureScale - 1.0) < 1e-6 && abs(arcCurvatureScale - 1.0) < 1e-6) {
        val halfTan = s / (1.0 + c)
        return G2Bezier(-extendedFraction, 0.0, (1.0 - 1.5 / (1.0 + c)) * halfTan, 0.0, halfTan, 0.0, s, 1.0 - c)
    }
    val radiusScale = 1.0 / arcCurvatureScale
    val shift = (1.0 - radiusScale) * INV_SQRT_2
    val endX = shift + s * radiusScale
    val endY = (1.0 - shift) - c * radiusScale
    val startX = -extendedFraction
    val dx = endX - startX
    val dy = endY
    val b = s.coerceAtLeast(1e-7)
    val c1 = -dy
    val c2 = dy * c - dx * s
    val lambda0 = (-c2 / b - 1.5 * bezierCurvatureScale * c1 * c1 / (b * b * b)).coerceAtLeast(0.0)
    val lambda3 = (-c1 / b).coerceAtLeast(0.0)
    return G2Bezier(startX, 0.0, startX + lambda0, 0.0, endX - lambda3 * c, endY - lambda3 * s, endX, endY)
}

private fun buildG2RoundedRectPath(
    width: Double,
    height: Double,
    tl: Double,
    tr: Double,
    br: Double,
    bl: Double,
): Path {
    val cx = width * 0.5
    val cy = height * 0.5
    fun axisRatio(halfSpan: Double, r: Double): Double =
        if (r <= 0.0) 1.0 else ((halfSpan / r - 1.0) / G2_EXTENDED_FRACTION).coerceIn(0.0, 1.0)

    val rTLV = axisRatio(cy, tl); val rTLH = axisRatio(cx, tl); val rTL = min(rTLV, rTLH)
    val rTRH = axisRatio(cx, tr); val rTRV = axisRatio(cy, tr); val rTR = min(rTRH, rTRV)
    val rBRV = axisRatio(cy, br); val rBRH = axisRatio(cx, br); val rBR = min(rBRV, rBRH)
    val rBLH = axisRatio(cx, bl); val rBLV = axisRatio(cy, bl); val rBL = min(rBLH, rBLV)

    val extTL = lerpDouble(G2_CAPSULE_EXTENDED_FRACTION, G2_EXTENDED_FRACTION, rTL)
    val extTR = lerpDouble(G2_CAPSULE_EXTENDED_FRACTION, G2_EXTENDED_FRACTION, rTR)
    val extBR = lerpDouble(G2_CAPSULE_EXTENDED_FRACTION, G2_EXTENDED_FRACTION, rBR)
    val extBL = lerpDouble(G2_CAPSULE_EXTENDED_FRACTION, G2_EXTENDED_FRACTION, rBL)

    val offTLV = -tl * extTL * rTLV; val offTLH = -tl * extTL * rTLH
    val offTRH = -tr * extTR * rTRH; val offTRV = -tr * extTR * rTRV
    val offBRV = -br * extBR * rBRV; val offBRH = -br * extBR * rBRH
    val offBLH = -bl * extBL * rBLH; val offBLV = -bl * extBL * rBLV

    return Path().apply {
        moveTo(0f, (tl - offTLV).toFloat())
        if (tl > 0.0) {
            val bV = resolveHalfCornerBezier(rTLV, rTL, extTL)
            val bH = resolveHalfCornerBezier(rTLH, rTL, extTL)
            val arcF = G2_ARC_FRACTION * rTL
            val arcScale = 1.0 / (1.0 + (G2_CURVATURE_SCALE - 1.0) * rTL)
            cubicTo((bV.p1y * tl).toFloat(), (tl - bV.p1x * tl).toFloat(), (bV.p2y * tl).toFloat(), (tl - bV.p2x * tl).toFloat(), (bV.p3y * tl).toFloat(), (tl - bV.p3x * tl).toFloat())
            addScaledArc(tl, tl, tl, arcScale, PI + PI * 0.25 * (1.0 - arcF), PI * 0.5 * arcF)
            cubicTo((tl - bH.p2x * tl).toFloat(), (bH.p2y * tl).toFloat(), (tl - bH.p1x * tl).toFloat(), (bH.p1y * tl).toFloat(), (tl - (bH.p0x * tl).coerceAtLeast(offTLH)).toFloat(), (bH.p0y * tl).toFloat())
        }
        lineTo((width - tr + offTRH).toFloat(), 0f)
        if (tr > 0.0) {
            val bH = resolveHalfCornerBezier(rTRH, rTR, extTR)
            val bV = resolveHalfCornerBezier(rTRV, rTR, extTR)
            val arcF = G2_ARC_FRACTION * rTR
            val arcScale = 1.0 / (1.0 + (G2_CURVATURE_SCALE - 1.0) * rTR)
            val x0 = width - tr
            cubicTo((x0 + bH.p1x * tr).toFloat(), (bH.p1y * tr).toFloat(), (x0 + bH.p2x * tr).toFloat(), (bH.p2y * tr).toFloat(), (x0 + bH.p3x * tr).toFloat(), (bH.p3y * tr).toFloat())
            addScaledArc(x0, tr, tr, arcScale, -PI * 0.5 + PI * 0.25 * (1.0 - arcF), PI * 0.5 * arcF)
            cubicTo((width - bV.p2y * tr).toFloat(), (tr - bV.p2x * tr).toFloat(), (width - bV.p1y * tr).toFloat(), (tr - bV.p1x * tr).toFloat(), (width - bV.p0y * tr).toFloat(), (tr - (bV.p0x * tr).coerceAtLeast(offTRV)).toFloat())
        }
        lineTo(width.toFloat(), (height - br + offBRV).toFloat())
        if (br > 0.0) {
            val bV = resolveHalfCornerBezier(rBRV, rBR, extBR)
            val bH = resolveHalfCornerBezier(rBRH, rBR, extBR)
            val arcF = G2_ARC_FRACTION * rBR
            val arcScale = 1.0 / (1.0 + (G2_CURVATURE_SCALE - 1.0) * rBR)
            val x0 = width - br; val y0 = height - br
            cubicTo((width - bV.p1y * br).toFloat(), (y0 + bV.p1x * br).toFloat(), (width - bV.p2y * br).toFloat(), (y0 + bV.p2x * br).toFloat(), (width - bV.p3y * br).toFloat(), (y0 + bV.p3x * br).toFloat())
            addScaledArc(x0, y0, br, arcScale, PI * 0.25 * (1.0 - arcF), PI * 0.5 * arcF)
            cubicTo((x0 + bH.p2x * br).toFloat(), (height - bH.p2y * br).toFloat(), (x0 + bH.p1x * br).toFloat(), (height - bH.p1y * br).toFloat(), (x0 + (bH.p0x * br).coerceAtLeast(offBRH)).toFloat(), (height - bH.p0y * br).toFloat())
        }
        lineTo((bl - offBLH).toFloat(), height.toFloat())
        if (bl > 0.0) {
            val bH = resolveHalfCornerBezier(rBLH, rBL, extBL)
            val bV = resolveHalfCornerBezier(rBLV, rBL, extBL)
            val arcF = G2_ARC_FRACTION * rBL
            val arcScale = 1.0 / (1.0 + (G2_CURVATURE_SCALE - 1.0) * rBL)
            val y0 = height - bl
            cubicTo((bl - bH.p1x * bl).toFloat(), (height - bH.p1y * bl).toFloat(), (bl - bH.p2x * bl).toFloat(), (height - bH.p2y * bl).toFloat(), (bl - bH.p3x * bl).toFloat(), (height - bH.p3y * bl).toFloat())
            addScaledArc(bl, y0, bl, arcScale, PI * 0.5 + PI * 0.25 * (1.0 - arcF), PI * 0.5 * arcF)
            cubicTo((bV.p2y * bl).toFloat(), (y0 + bV.p2x * bl).toFloat(), (bV.p1y * bl).toFloat(), (y0 + bV.p1x * bl).toFloat(), (bV.p0y * bl).toFloat(), (y0 + (bV.p0x * bl).coerceAtLeast(offBLV)).toFloat())
        }
        close()
    }
}

private fun buildHorizontalG2CapsulePath(width: Double, height: Double): Path {
    val r = height * 0.5
    val ratioH = ((width * 0.5 / r - 1.0) / G2_CAPSULE_EXTENDED_FRACTION).coerceIn(0.0, 1.0)
    val extH = G2_CAPSULE_EXTENDED_FRACTION * ratioH
    val offH = -r * extH
    val b = buildG2Bezier(extH, 0.0, lerpDouble(1.0, G2_CURVATURE_SCALE, ratioH), 1.0)
    val bezRad = PI * 0.25
    val sweepRad = PI * 0.5
    return Path().apply {
        moveTo(0f, r.toFloat())
        addScaledArc(r, r, r, 1.0, PI * 0.5 + bezRad, sweepRad)
        cubicTo((r - b.p2x * r).toFloat(), (b.p2y * r).toFloat(), (r - b.p1x * r).toFloat(), (b.p1y * r).toFloat(), (r - (b.p0x * r).coerceAtLeast(offH)).toFloat(), (b.p0y * r).toFloat())
        val rx = width - r
        lineTo((rx + offH).toFloat(), 0f)
        cubicTo((rx + b.p1x * r).toFloat(), (b.p1y * r).toFloat(), (rx + b.p2x * r).toFloat(), (b.p2y * r).toFloat(), (rx + b.p3x * r).toFloat(), (b.p3y * r).toFloat())
        addScaledArc(rx, r, r, 1.0, -(PI * 0.5 - bezRad), sweepRad)
        cubicTo((rx + b.p2x * r).toFloat(), (height - b.p2y * r).toFloat(), (rx + b.p1x * r).toFloat(), (height - b.p1y * r).toFloat(), (rx + (b.p0x * r).coerceAtLeast(offH)).toFloat(), (height - b.p0y * r).toFloat())
        lineTo((r - offH).toFloat(), height.toFloat())
        cubicTo((r - b.p1x * r).toFloat(), (height - b.p1y * r).toFloat(), (r - b.p2x * r).toFloat(), (height - b.p2y * r).toFloat(), (r - b.p3x * r).toFloat(), (height - b.p3y * r).toFloat())
        close()
    }
}

private fun buildVerticalG2CapsulePath(width: Double, height: Double): Path {
    val r = width * 0.5
    val ratioV = ((height * 0.5 / r - 1.0) / G2_CAPSULE_EXTENDED_FRACTION).coerceIn(0.0, 1.0)
    val extV = G2_CAPSULE_EXTENDED_FRACTION * ratioV
    val offV = -r * extV
    val b = buildG2Bezier(extV, 0.0, lerpDouble(1.0, G2_CURVATURE_SCALE, ratioV), 1.0)
    val bezRad = PI * 0.25
    val sweepRad = PI * 0.5
    return Path().apply {
        moveTo(0f, (r - offV).toFloat())
        cubicTo((b.p1y * r).toFloat(), (r - b.p1x * r).toFloat(), (b.p2y * r).toFloat(), (r - b.p2x * r).toFloat(), (b.p3y * r).toFloat(), (r - b.p3x * r).toFloat())
        addScaledArc(r, r, r, 1.0, -(PI - bezRad), sweepRad)
        cubicTo((width - b.p2y * r).toFloat(), (r - b.p2x * r).toFloat(), (width - b.p1y * r).toFloat(), (r - b.p1x * r).toFloat(), (width - b.p0y * r).toFloat(), (r - (b.p0x * r).coerceAtLeast(offV)).toFloat())
        val by = height - r
        lineTo(width.toFloat(), (by + offV).toFloat())
        cubicTo((width - b.p1y * r).toFloat(), (by + b.p1x * r).toFloat(), (width - b.p2y * r).toFloat(), (by + b.p2x * r).toFloat(), (width - b.p3y * r).toFloat(), (by + b.p3x * r).toFloat())
        addScaledArc(r, by, r, 1.0, bezRad, sweepRad)
        cubicTo((b.p2y * r).toFloat(), (by + b.p2x * r).toFloat(), (b.p1y * r).toFloat(), (by + b.p1x * r).toFloat(), (b.p0y * r).toFloat(), (by + (b.p0x * r).coerceAtLeast(offV)).toFloat())
        close()
    }
}

private fun Path.addScaledArc(
    cx: Double,
    cy: Double,
    radius: Double,
    radiusScale: Double,
    startAngleRad: Double,
    sweepAngleRad: Double,
) {
    if (abs(sweepAngleRad) <= 1e-5) return
    val mid = startAngleRad + sweepAngleRad * 0.5
    val shift = radius * (1.0 - radiusScale)
    val acx = cx + cos(mid) * shift
    val acy = cy + sin(mid) * shift
    val ar = radius * radiusScale
    arcTo(
        rect = Rect((acx - ar).toFloat(), (acy - ar).toFloat(), (acx + ar).toFloat(), (acy + ar).toFloat()),
        startAngleDegrees = (startAngleRad * RAD_TO_DEG).toFloat(),
        sweepAngleDegrees = (sweepAngleRad * RAD_TO_DEG).toFloat(),
        forceMoveTo = false,
    )
}
