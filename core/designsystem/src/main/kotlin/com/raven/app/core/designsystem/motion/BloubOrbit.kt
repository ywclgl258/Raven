package com.raven.app.core.designsystem.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val TWO_PI: Float = (2.0 * PI).toFloat()

/**
 * One depth-sorted polyline arc of a tilted 3D orbital ring, split at the `z = 0` plane so
 * back segments (`isFront = false`) draw behind the body and front segments (`isFront = true`)
 * draw cleanly in front of it.
 */
class BloubOrbitArc(
    val ringIndex: Int,
    val isFront: Boolean,
    val pointsXY: FloatArray,
    val avgDepth: Float,
    val alpha: Float,
    val strokeScale: Float,
) {
    val pointCount: Int get() = pointsXY.size / 2

    fun xAt(index: Int): Float = pointsXY[index * 2]

    fun yAt(index: Int): Float = pointsXY[index * 2 + 1]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BloubOrbitArc) return false
        return ringIndex == other.ringIndex &&
            isFront == other.isFront &&
            avgDepth == other.avgDepth &&
            alpha == other.alpha &&
            strokeScale == other.strokeScale &&
            pointsXY.contentEquals(other.pointsXY)
    }

    override fun hashCode(): Int {
        var result = ringIndex
        result = 31 * result + isFront.hashCode()
        result = 31 * result + pointsXY.contentHashCode()
        result = 31 * result + avgDepth.hashCode()
        result = 31 * result + alpha.hashCode()
        result = 31 * result + strokeScale.hashCode()
        return result
    }
}

private const val ORBIT_SEGMENTS: Int = 56

/**
 * Computes two tilted 3D orthographic orbital rings at time [t] and radius [scale], splitting
 * each ring at `z = 0` into back (`isFront = false`) and front (`isFront = true`) arcs sorted
 * ascending by [BloubOrbitArc.avgDepth].
 */
fun computeOrbitArcs(
    t: Float,
    scale: Float = 1f,
): List<BloubOrbitArc> {
    if (!scale.isFinite() || scale <= 0f) return emptyList()
    val safeT = if (t.isFinite()) t else 0f

    val arcs = ArrayList<BloubOrbitArc>(4)
    val ringSpecs = arrayOf(
        // Primary HarmonyOS Brand orbit
        floatArrayOf(1.18f, 1.12f, -0.44f, 1.85f, 0.92f, 1.0f),
        // Secondary subtle counter-tilted ink/rim orbit
        floatArrayOf(1.34f, 1.04f, 0.58f, -1.35f, 0.54f, 0.78f),
    )

    for (ringIdx in ringSpecs.indices) {
        val spec = ringSpecs[ringIdx]
        val radius = spec[0] * scale
        val tiltX = spec[1] + 0.14f * sin(safeT * 1.1f + ringIdx * 1.7f)
        val tiltZ = spec[2] + 0.10f * cos(safeT * 0.85f + ringIdx)
        val spin = safeT * spec[3] + ringIdx * 1.1f
        val baseAlpha = spec[4]
        val strokeScale = spec[5]

        val cosTx = cos(tiltX)
        val sinTx = sin(tiltX)
        val cosTz = cos(tiltZ)
        val sinTz = sin(tiltZ)

        val xs = FloatArray(ORBIT_SEGMENTS)
        val ys = FloatArray(ORBIT_SEGMENTS)
        val zs = FloatArray(ORBIT_SEGMENTS)

        for (i in 0 until ORBIT_SEGMENTS) {
            val angle = spin + TWO_PI * i / ORBIT_SEGMENTS
            val cx = radius * cos(angle)
            val cy = radius * sin(angle)

            // Tilt around X so ring spans depth z, then rotate in screen plane by tiltZ
            val y1 = cy * cosTx
            val z1 = cy * sinTx
            val x2 = cx * cosTz - y1 * sinTz
            val y2 = cx * sinTz + y1 * cosTz

            xs[i] = x2
            ys[i] = y2
            zs[i] = z1
        }

        // Locate sign transitions along the closed ring so each front/back arc is continuous
        var firstCrossIdx = -1
        for (i in 0 until ORBIT_SEGMENTS) {
            val next = (i + 1) % ORBIT_SEGMENTS
            if ((zs[i] >= 0f) != (zs[next] >= 0f)) {
                firstCrossIdx = i
                break
            }
        }

        if (firstCrossIdx == -1) {
            val isFront = zs[0] >= 0f
            val coords = FloatArray((ORBIT_SEGMENTS + 1) * 2)
            var zSum = 0f
            for (i in 0..ORBIT_SEGMENTS) {
                val idx = i % ORBIT_SEGMENTS
                coords[i * 2] = xs[idx]
                coords[i * 2 + 1] = ys[idx]
                if (i < ORBIT_SEGMENTS) zSum += zs[idx]
            }
            val avgDepth = zSum / ORBIT_SEGMENTS
            arcs.add(
                BloubOrbitArc(
                    ringIndex = ringIdx,
                    isFront = isFront,
                    pointsXY = coords,
                    avgDepth = avgDepth,
                    alpha = (baseAlpha * if (isFront) 1f else 0.42f).coerceIn(0f, 1f),
                    strokeScale = strokeScale,
                ),
            )
            continue
        }

        // Walk starting immediately after firstCrossIdx and split into contiguous front/back runs
        val frontPts = ArrayList<Float>((ORBIT_SEGMENTS + 4) * 2)
        val backPts = ArrayList<Float>((ORBIT_SEGMENTS + 4) * 2)
        var frontZSum = 0f
        var frontZCount = 0
        var backZSum = 0f
        var backZCount = 0

        for (step in 0 until ORBIT_SEGMENTS) {
            val curr = (firstCrossIdx + 1 + step) % ORBIT_SEGMENTS
            val next = (curr + 1) % ORBIT_SEGMENTS
            val currFront = zs[curr] >= 0f
            val nextFront = zs[next] >= 0f

            if (step == 0) {
                val prev = (curr - 1 + ORBIT_SEGMENTS) % ORBIT_SEGMENTS
                val zPrev = zs[prev]
                val zCurr = zs[curr]
                val frac = (abs(zPrev) / abs(zCurr - zPrev).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
                val crossX = xs[prev] + (xs[curr] - xs[prev]) * frac
                val crossY = ys[prev] + (ys[curr] - ys[prev]) * frac
                val target = if (currFront) frontPts else backPts
                target.add(crossX)
                target.add(crossY)
            }

            if (currFront) {
                frontPts.add(xs[curr])
                frontPts.add(ys[curr])
                frontZSum += zs[curr]
                frontZCount++
            } else {
                backPts.add(xs[curr])
                backPts.add(ys[curr])
                backZSum += zs[curr]
                backZCount++
            }

            if (currFront != nextFront) {
                val zCurr = zs[curr]
                val zNext = zs[next]
                val frac = (abs(zCurr) / abs(zNext - zCurr).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
                val crossX = xs[curr] + (xs[next] - xs[curr]) * frac
                val crossY = ys[curr] + (ys[next] - ys[curr]) * frac
                if (currFront) {
                    frontPts.add(crossX)
                    frontPts.add(crossY)
                    if (step < ORBIT_SEGMENTS - 1) {
                        backPts.add(crossX)
                        backPts.add(crossY)
                    }
                } else {
                    backPts.add(crossX)
                    backPts.add(crossY)
                    if (step < ORBIT_SEGMENTS - 1) {
                        frontPts.add(crossX)
                        frontPts.add(crossY)
                    }
                }
            }
        }

        if (backPts.size >= 4) {
            arcs.add(
                BloubOrbitArc(
                    ringIndex = ringIdx,
                    isFront = false,
                    pointsXY = backPts.toFloatArray(),
                    avgDepth = if (backZCount > 0) backZSum / backZCount else -0.5f * radius,
                    alpha = (baseAlpha * 0.42f).coerceIn(0f, 1f),
                    strokeScale = strokeScale * 0.85f,
                ),
            )
        }
        if (frontPts.size >= 4) {
            arcs.add(
                BloubOrbitArc(
                    ringIndex = ringIdx,
                    isFront = true,
                    pointsXY = frontPts.toFloatArray(),
                    avgDepth = if (frontZCount > 0) frontZSum / frontZCount else 0.5f * radius,
                    alpha = baseAlpha.coerceIn(0f, 1f),
                    strokeScale = strokeScale,
                ),
            )
        }
    }

    arcs.sortBy { it.avgDepth }
    return arcs
}
