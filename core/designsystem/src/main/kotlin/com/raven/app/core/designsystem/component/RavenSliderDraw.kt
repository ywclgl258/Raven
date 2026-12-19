package com.raven.app.core.designsystem.component

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import kotlin.math.abs

internal data class SliderDrawColors(
    val colors: RavenExtendedColors,
    val activeTrack: Color,
    val inactiveTrack: Color,
    val thumb: Color,
)

internal data class SliderTrackLayout(
    val trackStart: Float,
    val trackEnd: Float,
    val trackWidth: Float,
    val centerY: Float,
    val thumbX: Float,
    val trackHeight: Float,
    val disabledAlpha: Float,
)

internal fun computeSliderTrackLayout(
    widthPx: Float,
    heightPx: Float,
    padPx: Float,
    trackHeightPx: Float,
    normalizedFraction: Float,
    enabled: Boolean,
    isRtl: Boolean,
): SliderTrackLayout {
    val trackStart = padPx
    val trackEnd = (widthPx - padPx).coerceAtLeast(trackStart + 1f)
    val trackWidth = trackEnd - trackStart
    val visualFraction = if (isRtl) 1f - normalizedFraction else normalizedFraction
    return SliderTrackLayout(
        trackStart = trackStart,
        trackEnd = trackEnd,
        trackWidth = trackWidth,
        centerY = heightPx * 0.5f,
        thumbX = trackStart + trackWidth * visualFraction,
        trackHeight = trackHeightPx,
        disabledAlpha = if (enabled) 1f else 0.42f,
    )
}

internal fun DrawScope.drawRavenSliderTrack(
    layout: SliderTrackLayout,
    palette: SliderDrawColors,
    normalizedFraction: Float,
    emphasis: Float,
    tickFractions: List<Float>,
    enabled: Boolean,
    isRtl: Boolean,
    reduceTransparency: Boolean,
) {
    val trackTop = layout.centerY - layout.trackHeight * 0.5f
    val trackCorner = CornerRadius(layout.trackHeight * 0.5f, layout.trackHeight * 0.5f)
    val activeLeft = if (isRtl) layout.thumbX else layout.trackStart
    val activeRight = if (isRtl) layout.trackEnd else layout.thumbX
    val activeWidth = (activeRight - activeLeft).coerceAtLeast(0f)

    // 1. Recessed obsidian inactive track groove
    drawRoundRect(
        color = palette.inactiveTrack.copy(alpha = layout.disabledAlpha),
        topLeft = Offset(layout.trackStart, trackTop),
        size = Size(layout.trackWidth, layout.trackHeight),
        cornerRadius = trackCorner,
    )
    if (!reduceTransparency) {
        drawRoundRect(
            color = palette.colors.hairline.copy(alpha = 0.08f * layout.disabledAlpha),
            topLeft = Offset(layout.trackStart, trackTop),
            size = Size(layout.trackWidth, layout.trackHeight),
            cornerRadius = trackCorner,
            style = Stroke(width = 0.5.dp.toPx()),
        )
    }

    // 2. Cinema Crimson luminous active beam + soft aura
    if (activeWidth > 0.5f) {
        val activeStartColor = palette.activeTrack.copy(alpha = 0.78f * layout.disabledAlpha)
        val activeEndColor = palette.activeTrack.copy(alpha = layout.disabledAlpha)
        val gradientColors = if (isRtl) {
            listOf(activeEndColor, activeStartColor)
        } else {
            listOf(activeStartColor, activeEndColor)
        }
        if (!reduceTransparency && enabled) {
            val glowHeight = layout.trackHeight + 4.dp.toPx() * (0.45f + 0.55f * emphasis)
            drawRoundRect(
                color = palette.activeTrack.copy(alpha = 0.16f + 0.10f * emphasis),
                topLeft = Offset(activeLeft, layout.centerY - glowHeight * 0.5f),
                size = Size(activeWidth, glowHeight),
                cornerRadius = CornerRadius(glowHeight * 0.5f, glowHeight * 0.5f),
            )
        }
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = gradientColors,
                startX = activeLeft,
                endX = activeRight,
            ),
            topLeft = Offset(activeLeft, trackTop),
            size = Size(activeWidth, layout.trackHeight),
            cornerRadius = trackCorner,
        )
    }

    // 3. Discrete tick micro-dots when steps > 0
    if (tickFractions.isNotEmpty()) {
        val tickRadius = 1.35.dp.toPx()
        val thumbExclusionPx = SliderRestThumbRadius.toPx() + 2.dp.toPx()
        for (tick in tickFractions) {
            val tickVisual = if (isRtl) 1f - tick else tick
            val tickX = layout.trackStart + layout.trackWidth * tickVisual
            if (abs(tickX - layout.thumbX) < thumbExclusionPx) continue
            val isTickActive = tick <= normalizedFraction + 0.0005f
            drawCircle(
                color = if (isTickActive) {
                    palette.colors.inkPrimary.copy(alpha = 0.72f * layout.disabledAlpha)
                } else {
                    palette.colors.controlStroke.copy(alpha = layout.disabledAlpha)
                },
                radius = tickRadius,
                center = Offset(tickX, layout.centerY),
            )
        }
    }
}

internal fun DrawScope.drawRavenSliderThumb(
    layout: SliderTrackLayout,
    palette: SliderDrawColors,
    emphasis: Float,
    enabled: Boolean,
    isFocused: Boolean,
    reduceTransparency: Boolean,
) {
    val thumbCenter = Offset(layout.thumbX, layout.centerY)
    val thumbRadius = lerpSlider(SliderRestThumbRadius.toPx(), SliderDragThumbRadius.toPx(), emphasis)

    if (!reduceTransparency && enabled && (emphasis > 0.02f || isFocused)) {
        val haloFactor = maxOf(emphasis, if (isFocused) 0.7f else 0f)
        val haloRadius = lerpSlider(thumbRadius * 1.2f, SliderThumbHaloRadius.toPx(), haloFactor)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.activeTrack.copy(alpha = 0.34f * haloFactor),
                    palette.activeTrack.copy(alpha = 0.10f * haloFactor),
                    Color.Transparent,
                ),
                center = thumbCenter,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = thumbCenter,
        )
    }

    if (enabled) {
        drawCircle(
            color = palette.colors.canvas.copy(alpha = 0.45f),
            radius = thumbRadius + 0.75.dp.toPx(),
            center = Offset(layout.thumbX, layout.centerY + 1.dp.toPx()),
        )
    }

    val resolvedThumbFill = if (enabled) palette.thumb else palette.colors.inkTertiary.copy(alpha = 0.65f)
    if (enabled && emphasis > 0.05f && !reduceTransparency) {
        // v4.0 transient Clear (ULTRA_THIN) glass thumb only while pressed/dragging.
        drawCircle(
            brush = Brush.verticalGradient(
                colors = listOf(
                    palette.colors.surface3.copy(alpha = 0.44f),
                    palette.colors.surface2.copy(alpha = 0.32f),
                    palette.colors.surface1.copy(alpha = 0.40f),
                ),
                startY = thumbCenter.y - thumbRadius,
                endY = thumbCenter.y + thumbRadius,
            ),
            radius = thumbRadius,
            center = thumbCenter,
        )
        drawCircle(
            color = palette.colors.lightRimTop.copy(alpha = 0.22f * emphasis),
            radius = thumbRadius,
            center = thumbCenter,
            style = Stroke(width = 1.2.dp.toPx()),
        )
    } else {
        drawCircle(
            color = resolvedThumbFill,
            radius = thumbRadius,
            center = thumbCenter,
        )
    }

    val bezelColor = when {
        !enabled -> palette.colors.outlineSubtle
        emphasis > 0.05f || isFocused -> palette.activeTrack.copy(alpha = 0.65f + 0.35f * emphasis)
        else -> palette.colors.canvas.copy(alpha = 0.28f)
    }
    drawCircle(
        color = bezelColor,
        radius = thumbRadius - 0.75.dp.toPx(),
        center = thumbCenter,
        style = Stroke(width = (1.dp + 0.75.dp * emphasis).toPx()),
    )

    val coreRadius = lerpSlider(2.2.dp.toPx(), 3.2.dp.toPx(), emphasis)
    drawCircle(
        color = palette.activeTrack.copy(alpha = if (enabled) 0.92f else 0.45f),
        radius = coreRadius,
        center = thumbCenter,
    )
}

internal fun lerpSlider(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
