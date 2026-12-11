package com.raven.app.core.designsystem.component

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.motion.BloubOrbitArc
import com.raven.app.core.designsystem.motion.loopNoise
import kotlin.math.PI
import kotlin.math.sin

internal fun DrawScope.drawOrbitArc(
    arc: BloubOrbitArc,
    centerX: Float,
    centerY: Float,
    primaryColor: Color,
    secondaryColor: Color,
    baseStrokePx: Float,
    arcPath: Path,
) {
    if (arc.pointCount < 2) return
    arcPath.reset()
    arcPath.moveTo(centerX + arc.xAt(0), centerY + arc.yAt(0))
    for (i in 1 until arc.pointCount) {
        arcPath.lineTo(centerX + arc.xAt(i), centerY + arc.yAt(i))
    }
    val tint = if (arc.ringIndex == 0) primaryColor else secondaryColor
    drawPath(
        path = arcPath,
        color = tint.copy(alpha = arc.alpha),
        style = Stroke(
            width = (baseStrokePx * arc.strokeScale).coerceAtLeast(0.75f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

internal fun DrawScope.drawFeatherCrest(
    centerX: Float,
    centerY: Float,
    baseRadius: Float,
    sx: Float,
    sy: Float,
    bodyRotRad: Float,
    swayDeg: Float,
    crestColor: Color,
    rimHighlightColor: Color,
    crestPath: Path,
) {
    val rotDegrees = (bodyRotRad * 180f / PI.toFloat()) + swayDeg
    val anchorX = centerX - baseRadius * 0.42f * sx
    val anchorY = centerY - baseRadius * 0.78f * sy

    crestPath.reset()
    crestPath.moveTo(anchorX + baseRadius * 0.14f, anchorY + baseRadius * 0.04f)
    crestPath.cubicTo(
        anchorX + baseRadius * 0.08f,
        anchorY - baseRadius * 0.22f,
        anchorX - baseRadius * 0.14f,
        anchorY - baseRadius * 0.40f,
        anchorX - baseRadius * 0.36f,
        anchorY - baseRadius * 0.38f,
    )
    crestPath.cubicTo(
        anchorX - baseRadius * 0.20f,
        anchorY - baseRadius * 0.22f,
        anchorX - baseRadius * 0.12f,
        anchorY - baseRadius * 0.12f,
        anchorX - baseRadius * 0.08f,
        anchorY - baseRadius * 0.06f,
    )
    crestPath.cubicTo(
        anchorX - baseRadius * 0.24f,
        anchorY - baseRadius * 0.14f,
        anchorX - baseRadius * 0.38f,
        anchorY - baseRadius * 0.14f,
        anchorX - baseRadius * 0.46f,
        anchorY - baseRadius * 0.06f,
    )
    crestPath.cubicTo(
        anchorX - baseRadius * 0.30f,
        anchorY + baseRadius * 0.02f,
        anchorX - baseRadius * 0.14f,
        anchorY + baseRadius * 0.08f,
        anchorX + baseRadius * 0.14f,
        anchorY + baseRadius * 0.04f,
    )
    crestPath.close()

    rotate(degrees = rotDegrees, pivot = Offset(centerX, centerY)) {
        drawPath(path = crestPath, color = crestColor)
        drawPath(
            path = crestPath,
            color = rimHighlightColor.copy(alpha = 0.28f),
            style = Stroke(width = 0.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

internal fun DrawScope.drawBeanEyes(
    mood: BloubMood,
    t: Float,
    motionReduced: Boolean,
    winkAmount: Float,
    geometry: BeanEyesGeometry,
    palette: BeanEyesPalette,
    mouthPath: Path,
) {
    val gazeX = if (motionReduced) {
        if (mood == BloubMood.EMPTY) geometry.baseRadius * 0.06f else 0f
    } else {
        val period = if (mood == BloubMood.SEARCHING) 2.2f else 4.4f
        loopNoise(t, period = period, seed = 1.7f) * geometry.baseRadius * 0.12f
    }
    val gazeY = if (motionReduced) {
        if (mood == BloubMood.EMPTY) -geometry.baseRadius * 0.04f else 0f
    } else {
        val period = if (mood == BloubMood.SEARCHING) 2.7f else 5.3f
        loopNoise(t, period = period, seed = 3.9f) * geometry.baseRadius * 0.07f
    }

    // Periodic natural blink every ~3.8s
    val blinkCycle = if (motionReduced) 1f else (t % 3.8f)
    val autoBlink = if (!motionReduced && blinkCycle < 0.16f) {
        sin((blinkCycle / 0.16f) * PI.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val eyeSpacing = geometry.baseRadius * 0.34f
    val eyeWidth = geometry.baseRadius * 0.145f
    val baseEyeHeight = when (mood) {
        BloubMood.ORBIT -> geometry.baseRadius * 0.18f
        BloubMood.ERROR -> geometry.baseRadius * 0.21f
        BloubMood.SUCCESS -> geometry.baseRadius * 0.19f
        else -> geometry.baseRadius * 0.23f
    }

    val rotDegrees = (geometry.bodyRotRad * 180f / PI.toFloat())
    val eyeColor = if (mood == BloubMood.ERROR) palette.accentColor else palette.inkColor

    rotate(degrees = rotDegrees, pivot = Offset(geometry.centerX, geometry.centerY)) {
        for (side in -1..1 step 2) {
            val isRightEye = side > 0
            val blinkScale = (1f - autoBlink * 0.88f) *
                if (isRightEye) (1f - winkAmount * 0.85f) else 1f
            val h = (baseEyeHeight * blinkScale).coerceAtLeast(geometry.baseRadius * 0.04f)
            val ex = geometry.centerX + side * eyeSpacing * 0.5f + gazeX
            val ey = geometry.centerY - geometry.baseRadius * 0.04f + gazeY
            val tiltDeg = when (mood) {
                BloubMood.ERROR -> side * -16f
                BloubMood.SUCCESS -> side * 10f
                BloubMood.EMPTY -> -6f
                else -> 0f
            }

            rotate(degrees = tiltDeg, pivot = Offset(ex, ey)) {
                drawRoundRect(
                    color = eyeColor,
                    topLeft = Offset(ex - eyeWidth * 0.5f, ey - h * 0.5f),
                    size = Size(eyeWidth, h),
                    cornerRadius = CornerRadius(eyeWidth * 0.5f, eyeWidth * 0.5f),
                )
            }
        }

        val mouthStrokePx = (geometry.baseRadius * 0.075f).coerceAtLeast(1.2.dp.toPx())
        val mouthX = geometry.centerX + gazeX * 0.7f
        val mouthY = geometry.centerY + geometry.baseRadius * 0.24f + gazeY * 0.6f
        val mouthHalfW = geometry.baseRadius * 0.16f

        if (winkAmount > 0.1f || mood == BloubMood.SUCCESS) {
            val smileAlpha = if (mood == BloubMood.SUCCESS) {
                1f
            } else {
                ((winkAmount - 0.1f) / 0.25f).coerceIn(0f, 1f)
            }
            mouthPath.reset()
            mouthPath.moveTo(mouthX - mouthHalfW, mouthY - geometry.baseRadius * 0.02f)
            mouthPath.quadraticTo(
                mouthX,
                mouthY + geometry.baseRadius * 0.10f,
                mouthX + mouthHalfW,
                mouthY - geometry.baseRadius * 0.02f,
            )
            drawPath(
                path = mouthPath,
                color = palette.inkColor.copy(alpha = smileAlpha),
                style = Stroke(width = mouthStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        } else if (mood == BloubMood.ERROR) {
            val waveW = mouthHalfW * 1.1f
            val waveAmp = geometry.baseRadius * 0.045f
            mouthPath.reset()
            mouthPath.moveTo(mouthX - waveW, mouthY + waveAmp * 0.3f)
            mouthPath.cubicTo(
                mouthX - waveW * 0.45f,
                mouthY - waveAmp,
                mouthX - waveW * 0.15f,
                mouthY + waveAmp,
                mouthX,
                mouthY,
            )
            mouthPath.cubicTo(
                mouthX + waveW * 0.15f,
                mouthY - waveAmp,
                mouthX + waveW * 0.45f,
                mouthY + waveAmp,
                mouthX + waveW,
                mouthY - waveAmp * 0.3f,
            )
            drawPath(
                path = mouthPath,
                color = palette.errorColor,
                style = Stroke(width = mouthStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
