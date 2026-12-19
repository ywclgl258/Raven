package com.raven.app.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun RavenVisualHudShell(
    modifier: Modifier,
    reduceTransparency: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (reduceTransparency) {
        Box(
            modifier = modifier
                .clip(RavenShapes.PillShape)
                .background(colors.surface2, RavenShapes.PillShape)
                .border(1.dp, colors.controlStroke, RavenShapes.PillShape),
            contentAlignment = Alignment.Center,
        ) { content() }
    } else {
        RavenGlassSurface(
            modifier = modifier,
            variant = RavenGlassVariant.Clear,
            tier = RavenMaterialTier.ULTRA_THIN,
            shape = RavenShapes.PillShape,
            borderColor = colors.lightRimTop,
            borderWidth = 1.5.dp,
            contentAlignment = Alignment.Center,
            refractionCornerRadius = 64.dp,
        ) { content() }
    }
}

@Composable
internal fun RavenVisualHudBar(
    fraction: Float,
    accentColor: Color,
    reduceTransparency: Boolean,
) {
    val colors = LocalRavenColors.current
    Canvas(modifier = Modifier.width(108.dp).height(5.dp)) {
        val h = size.height
        val corner = CornerRadius(h * 0.5f, h * 0.5f)
        drawRoundRect(color = colors.surface3, topLeft = Offset.Zero, size = size, cornerRadius = corner)
        if (!reduceTransparency) {
            drawRoundRect(
                color = colors.hairline,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
                style = Stroke(width = 0.5.dp.toPx()),
            )
        }
        if (fraction > 0.005f) {
            val fillW = (size.width * fraction).coerceAtLeast(h.coerceAtMost(size.width))
            if (!reduceTransparency) {
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.22f),
                    topLeft = Offset(0f, -1.dp.toPx()),
                    size = Size(fillW, h + 2.dp.toPx()),
                    cornerRadius = CornerRadius((h + 2.dp.toPx()) * 0.5f),
                )
            }
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(accentColor.copy(alpha = 0.78f), accentColor),
                    startX = 0f,
                    endX = fillW,
                ),
                topLeft = Offset.Zero,
                size = Size(fillW, h),
                cornerRadius = corner,
            )
            if (fraction < 0.99f && fillW > h) {
                drawCircle(
                    color = colors.inkPrimary.copy(alpha = 0.75f),
                    radius = h * 0.34f,
                    center = Offset(fillW - h * 0.5f, h * 0.5f),
                )
            }
        }
    }
}
