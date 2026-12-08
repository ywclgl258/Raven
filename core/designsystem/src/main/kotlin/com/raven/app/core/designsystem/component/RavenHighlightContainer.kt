package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Container that draws a shared spring-gliding highlight surface behind whichever child registered
 * with [ravenHighlightTarget] matches [activeKey] (animate-ui "Highlight" primitive).
 */
@Composable
fun RavenHighlightContainer(
    activeKey: Any?,
    modifier: Modifier = Modifier,
    state: RavenHighlightState = rememberRavenHighlightState(),
    shape: Shape = RavenShapes.PillShape,
    containerColor: Color = LocalRavenColors.current.primaryCtaContainer,
    borderColor: Color = Color.Transparent,
    borderWidth: Dp = 0.dp,
    content: @Composable BoxScope.(RavenHighlightState) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    state.bindInitialKey(activeKey)
    LaunchedEffect(activeKey, motionReduced) {
        state.select(activeKey, motionReduced)
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onPlaced { coords -> state.updateContainerCoords(coords) }
            .ravenMotionFrameRate(active = state.isAnimating)
            .drawBehind {
                // Observe layout/selection changes strictly in draw scope.
                @Suppress("UNUSED_VARIABLE")
                val version = state.drawVersion
                val rect = state.currentDrawRect() ?: return@drawBehind
                val outlineSize = Size(rect.width, rect.height)
                translate(left = rect.left, top = rect.top) {
                    if (shape == RavenShapes.PillShape) {
                        val radius = CornerRadius(rect.height * 0.5f, rect.height * 0.5f)
                        drawRoundRect(
                            color = containerColor,
                            topLeft = Offset.Zero,
                            size = outlineSize,
                            cornerRadius = radius,
                        )
                        if (borderColor != Color.Transparent && borderWidth > 0.dp) {
                            drawRoundRect(
                                color = borderColor,
                                topLeft = Offset.Zero,
                                size = outlineSize,
                                cornerRadius = radius,
                                style = Stroke(width = borderWidth.toPx()),
                            )
                        }
                    } else {
                        val outline: Outline = shape.createOutline(outlineSize, layoutDirection, this)
                        drawOutline(outline = outline, color = containerColor)
                        if (borderColor != Color.Transparent && borderWidth > 0.dp) {
                            drawOutline(
                                outline = outline,
                                color = borderColor,
                                style = Stroke(width = borderWidth.toPx()),
                            )
                        }
                    }
                }
            },
    ) {
        content(state)
    }
}
