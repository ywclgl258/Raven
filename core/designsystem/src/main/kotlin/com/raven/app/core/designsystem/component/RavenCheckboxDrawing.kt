package com.raven.app.core.designsystem.component

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio

private val CheckboxCornerRadius = RavenShapes.BadgeRadius

internal fun RavenExtendedColors.checkboxSelectedGradientEnd(): Color =
    crimsonFill.takeIf { computeWcagContrastRatio(onCrimson, it) >= 3f } ?: crimson

internal fun DrawScope.drawRavenCheckboxBox(
    colors: RavenExtendedColors,
    fillColor: Color,
    selectedGradientEnd: Color,
    borderColor: Color,
    activeProgress: Float,
    isActive: Boolean,
    enabled: Boolean,
    reduceTransparency: Boolean,
    isFocused: Boolean,
) {
    val radiusPx = CheckboxCornerRadius.toPx()
    val corner = CornerRadius(radiusPx, radiusPx)

    if (activeProgress > 0.05f && enabled && !reduceTransparency) {
        val auraSpread = 2.dp.toPx() * activeProgress
        drawRoundRect(
            color = colors.accentGlow.copy(alpha = 0.24f * activeProgress),
            topLeft = Offset(-auraSpread, -auraSpread),
            size = Size(size.width + auraSpread * 2f, size.height + auraSpread * 2f),
            cornerRadius = CornerRadius(radiusPx + auraSpread, radiusPx + auraSpread),
        )
    }

    if (isActive && enabled && selectedGradientEnd != fillColor) {
        drawRoundRect(
            brush = Brush.verticalGradient(colors = listOf(fillColor, selectedGradientEnd)),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
    } else {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
    }

    val strokePx = if (isFocused && enabled) 1.5.dp.toPx() else 1.dp.toPx()
    val inset = strokePx * 0.5f
    val borderSize = Size(size.width - strokePx, size.height - strokePx)
    val innerCorner = CornerRadius((radiusPx - inset).coerceAtLeast(0f))
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(inset, inset),
        size = borderSize,
        cornerRadius = innerCorner,
        style = Stroke(width = strokePx),
    )
    if (enabled && !reduceTransparency && !isFocused) {
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    colors.lightRimTop.copy(alpha = if (isActive) 0.26f else 0.16f),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = size.height * 0.5f,
            ),
            topLeft = Offset(inset, inset),
            size = borderSize,
            cornerRadius = innerCorner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

internal fun DrawScope.drawRavenCheckboxGlyph(
    glyphColor: Color,
    checkProgress: Float,
    dashProgress: Float,
    fullCheckPath: Path,
    drawnCheckPath: Path,
    pathMeasure: PathMeasure,
) {
    val glyphStrokePx = 2.dp.toPx()

    if (checkProgress > 0.01f) {
        fullCheckPath.reset()
        fullCheckPath.moveTo(size.width * 0.24f, size.height * 0.52f)
        fullCheckPath.lineTo(size.width * 0.43f, size.height * 0.71f)
        fullCheckPath.lineTo(size.width * 0.77f, size.height * 0.32f)

        pathMeasure.setPath(fullCheckPath, forceClosed = false)
        drawnCheckPath.reset()
        pathMeasure.getSegment(
            startDistance = 0f,
            stopDistance = pathMeasure.length * checkProgress,
            destination = drawnCheckPath,
            startWithMoveTo = true,
        )
        drawPath(
            path = drawnCheckPath,
            color = glyphColor,
            style = Stroke(
                width = glyphStrokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }

    if (dashProgress > 0.01f) {
        val halfLen = size.width * 0.24f * dashProgress
        drawLine(
            color = glyphColor,
            start = Offset(center.x - halfLen, center.y),
            end = Offset(center.x + halfLen, center.y),
            strokeWidth = glyphStrokePx,
            cap = StrokeCap.Round,
        )
    }
}
